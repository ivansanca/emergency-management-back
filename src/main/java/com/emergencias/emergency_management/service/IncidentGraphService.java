package com.emergencias.emergency_management.service;

import com.emergencias.emergency_management.config.GroupingProperties;
import com.emergencias.emergency_management.dto.IncidentSummary;
import com.emergencias.emergency_management.dto.NearbyIncident;
import com.emergencias.emergency_management.dto.NearbyMatch;
import com.emergencias.emergency_management.exception.InvalidIncidentEventException;
import com.emergencias.emergency_management.messaging.event.IncidentEvent;
import com.emergencias.emergency_management.model.Incident;
import com.emergencias.emergency_management.model.IncidentSource;
import com.emergencias.emergency_management.model.IncidentStatus;
import com.emergencias.emergency_management.model.Zone;
import com.emergencias.emergency_management.repository.DecisionRuleRepository;
import com.emergencias.emergency_management.repository.IncidentRepository;
import com.emergencias.emergency_management.repository.ZoneRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Optional;

/**
 * Registers incidents in the graph.
 * <p>
 * Every event is stored as a {@code Detection} of an incident. A new incident
 * starts with its first detection. An automatic detection (satellite,
 * sensor) close in space and time to an open incident of the same type is
 * added to it instead of opening another one: a fire is seen by several
 * satellites and passes, and without grouping each one would be a separate
 * incident. Manual reports always open their own incident, because the
 * operator knows what they are reporting.
 */
@Service
@RequiredArgsConstructor
public class IncidentGraphService {

    private final IncidentRepository incidentRepository;
    private final ZoneRepository zoneRepository;
    private final DecisionRuleRepository decisionRuleRepository;
    private final GroupingProperties groupingProperties;

    /**
     * Registers the event as a new incident or as one more detection of an
     * open incident.
     * <p>
     * An event whose id is already registered, as an incident or as a
     * detection, is ignored and its incident is returned untouched. Kafka may
     * deliver an event more than once and clients may resend it, so
     * registering has to be idempotent. Keeping the id of every detection also
     * stops a hotspot fetched again after its incident was closed from opening
     * a new one.
     * <p>
     * The incident and its first detection are written in one transaction.
     * Registrations are serialised with a lock in the graph: automatic and
     * manual events have separate consumers, and without the lock a report
     * and a hotspot of the same fire processed at once could open two
     * incidents. The lock is held for a few milliseconds, the length of one
     * registration.
     * <p>
     * Repeated events are recognised before taking the lock, so that they do
     * not wait for it: after a restart or an outage most events are
     * duplicates. They are checked again once the lock is taken, in case
     * another consumer registered the same event while this one waited;
     * otherwise saving the incident would overwrite the one already stored.
     */
    @Transactional
    public IncidentSaveResult save(IncidentEvent event) {
        IncidentEventValidator.validate(event);

        Optional<Incident> existing = findRegistered(event.getId());
        if (existing.isPresent()) {
            return IncidentSaveResult.existing(existing.get());
        }

        incidentRepository.lockRegistrations();

        existing = findRegistered(event.getId());
        if (existing.isPresent()) {
            return IncidentSaveResult.existing(existing.get());
        }

        requireApplicableRule(event);

        Instant receivedAt = Instant.now();
        Instant observedAt = event.getOccurredAt() != null
                ? event.getOccurredAt()
                : receivedAt;

        Optional<Incident> open = incidentToJoin(event, observedAt);
        if (open.isPresent()) {
            Incident incident = open.get();
            incident.setDetectionCount(
                    recordDetection(incident.getId(), event, observedAt, receivedAt));
            return IncidentSaveResult.grouped(incident);
        }

        Zone zone = resolveZone(event);

        Incident incident = toIncident(event, zone, observedAt, receivedAt);

        incidentRepository.save(incident);
        incident.setDetectionCount(
                recordDetection(incident.getId(), event, observedAt, receivedAt));

        return IncidentSaveResult.created(incident);
    }

    /**
     * Rejects incidents that no active rule covers, such as an unknown type
     * or a severity outside the scale of its type. Accepting them would
     * register incidents that silently never get a recommendation. Valid
     * types and severities come from the rules in the graph, so new kinds of
     * emergency only need new rules.
     */
    public void requireApplicableRule(IncidentEvent event) {
        requireApplicableRule(event.getType(), event.getSeverity());
    }

    /**
     * Same check for a type and a severity, used when an operator changes the
     * severity of an incident: the new value must be one a new incident of
     * that type could have.
     */
    public void requireApplicableRule(String type, int severity) {
        if (!decisionRuleRepository.existsActiveRule(type, severity)) {

            throw new InvalidIncidentEventException(
                    "No hay ninguna regla activa para " + type
                            + " con gravedad " + severity);
        }
    }

    public void markNotified(String incidentId) {
        incidentRepository.markNotified(incidentId);
    }

    /**
     * Open incident of the same type that may be the same emergency as a new
     * report of an operator. Reports are never grouped automatically: the API
     * uses this to ask the operator before opening a second incident.
     * <p>
     * The rule is to ask whenever it cannot be told apart:
     * <ul>
     *   <li>By distance, when the report has coordinates: an incident with a
     *       detection within the radius of the type and the time window, the
     *       nearest if there are several.</li>
     *   <li>By municipality, when there is none by distance and one of the
     *       two has no position: an incident of the municipality of the
     *       report with a detection within the window, the most recently
     *       detected if there are several. A report without coordinates is
     *       compared with every incident of its municipality; a report with
     *       coordinates, only with those none of whose detections has a
     *       position, since the others have been measured already.</li>
     * </ul>
     * Types without a radius are not checked, as they are never grouped.
     * Neither is a report sent again after it was registered: otherwise a
     * client retrying its request would be told that its own incident is
     * nearby.
     *
     * @param zone municipality of the report, from {@link #resolveZone}
     */
    @Transactional(readOnly = true)
    public Optional<NearbyIncident> findNearbyOpenIncident(IncidentEvent event, Zone zone) {
        Optional<Double> radius = groupingProperties.radiusFor(event.getType());
        if (radius.isEmpty()
                || (event.getId() != null && findRegistered(event.getId()).isPresent())) {
            return Optional.empty();
        }

        Instant observedAt = event.getOccurredAt() != null
                ? event.getOccurredAt()
                : Instant.now();
        Instant from = observedAt.minus(groupingProperties.getWindow());
        Instant to = observedAt.plus(groupingProperties.getWindow());

        if (event.hasCoordinates()) {
            Optional<NearbyIncident> byDistance = incidentRepository.findIncidentToJoin(
                            event.getType(), event.getLatitude(), event.getLongitude(),
                            radius.get(), from, to)
                    .flatMap(incidentId -> toNearby(
                            incidentId, NearbyMatch.DISTANCE, distanceTo(incidentId, event)));
            if (byDistance.isPresent()) {
                return byDistance;
            }
        }

        return incidentRepository.findOpenIncidentInZone(
                        event.getType(), zone.getIneCode(), event.hasCoordinates(), from, to)
                .flatMap(incidentId -> toNearby(incidentId, NearbyMatch.ZONE, null));
    }

    /**
     * Municipality of an event: the one of its zone code or, without it, the
     * one whose capital is closest to its coordinates. It is an approximation:
     * the point may belong to a neighbouring municipality.
     * <p>
     * The API resolves it before answering, to reject an unknown location and
     * to compare a report with the incidents of its municipality, and the
     * registration resolves it again; zones are fixed data, so both get the
     * same one.
     *
     * @throws InvalidIncidentEventException if the zone code does not exist
     */
    @Transactional(readOnly = true)
    public Zone resolveZone(IncidentEvent event) {
        if (event.hasZoneCode()) {
            return zoneRepository.findById(event.getZoneCode())
                    .orElseThrow(() -> new InvalidIncidentEventException(
                            "Ubicación desconocida: no existe el municipio "
                                    + event.getZoneCode()));
        }

        return zoneRepository
                .findNearest(event.getLatitude(), event.getLongitude())
                .orElseThrow(() -> new InvalidIncidentEventException(
                        "Ubicación desconocida: no hay ningún municipio con coordenadas"));
    }

    /** Incident that holds the event, as its incident or as a detection. */
    private Optional<Incident> findRegistered(String eventId) {
        return incidentRepository.findById(eventId)
                .or(() -> incidentRepository.findIncidentIdByDetectionId(eventId)
                        .flatMap(incidentRepository::findById));
    }

    /**
     * Incident an automatic detection joins. Only automatic detections with
     * coordinates are grouped.
     */
    private Optional<Incident> incidentToJoin(IncidentEvent event, Instant observedAt) {
        if (!isAutomatic(event) || !event.hasCoordinates()) {
            return Optional.empty();
        }

        return findIncidentNear(event, observedAt);
    }

    /**
     * Open incident of the same type with a detection within the radius of
     * the type and the time window, the nearest if there are several.
     */
    private Optional<Incident> findIncidentNear(IncidentEvent event, Instant observedAt) {
        return groupingProperties.radiusFor(event.getType())
                .flatMap(radius -> incidentRepository.findIncidentToJoin(
                        event.getType(),
                        event.getLatitude(),
                        event.getLongitude(),
                        radius,
                        observedAt.minus(groupingProperties.getWindow()),
                        observedAt.plus(groupingProperties.getWindow())))
                .flatMap(incidentRepository::findById);
    }

    private Long distanceTo(String incidentId, IncidentEvent event) {
        return incidentRepository.distanceToIncident(
                        incidentId, event.getLatitude(), event.getLongitude())
                .map(Math::round)
                .orElse(null);
    }

    private Optional<NearbyIncident> toNearby(
            String incidentId, NearbyMatch match, Long distanceMeters) {

        return incidentRepository.findSummary(incidentId)
                .map(incident -> toNearby(incident, match, distanceMeters));
    }

    private static NearbyIncident toNearby(
            IncidentSummary incident, NearbyMatch match, Long distanceMeters) {

        return NearbyIncident.builder()
                .incidentId(incident.id())
                .type(incident.type())
                .severity(incident.severity())
                .source(incident.source())
                .detectionCount(incident.detectionCount())
                .lastDetectedAt(incident.lastDetectedAt())
                .match(match)
                .zoneName(incident.zoneName())
                .distanceMeters(distanceMeters)
                .build();
    }

    private static boolean isAutomatic(IncidentEvent event) {
        return event.getSource() != null && event.getSource() != IncidentSource.MANUAL;
    }

    private long recordDetection(
            String incidentId,
            IncidentEvent event,
            Instant observedAt,
            Instant receivedAt) {

        Long count = incidentRepository.addDetection(
                incidentId,
                event.getId(),
                event.getLatitude(),
                event.getLongitude(),
                observedAt,
                receivedAt,
                sourceOf(event).name());

        return count == null ? 0 : count;
    }

    private static IncidentSource sourceOf(IncidentEvent event) {
        return event.getSource() != null ? event.getSource() : IncidentSource.MANUAL;
    }

    private Incident toIncident(
            IncidentEvent event,
            Zone zone,
            Instant observedAt,
            Instant receivedAt) {

        Incident incident = new Incident(
                event.getId(),
                event.getType(),
                event.getSeverity(),
                event.getDescription(),
                IncidentStatus.ACTIVE,
                zone);

        incident.setLatitude(event.getLatitude());
        incident.setLongitude(event.getLongitude());
        incident.setReceivedAt(receivedAt);
        incident.setOccurredAt(observedAt);
        incident.setSource(sourceOf(event));
        incident.setNotified(false);

        return incident;
    }
}
