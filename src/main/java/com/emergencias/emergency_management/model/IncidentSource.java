package com.emergencias.emergency_management.model;

/**
 * Origin of an incident event. Every origin other than {@link #MANUAL} is an
 * automatic detection: it arrives through {@code emergency-events} and is
 * grouped by radius with the open incidents of its type.
 */
public enum IncidentSource {

    /** Report registered by an operator through the API. */
    MANUAL,

    /** Active fire hotspot detected by a satellite (NASA FIRMS). */
    FIRMS,

    /**
     * Alarm of a sensor network. The same value whether the network is real
     * or simulated: the simulator only stands in for the physical network.
     */
    SENSOR
}
