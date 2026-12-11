// Nombres en espanol de los tipos de incidente y de recurso, y escala de gravedad de cada tipo de incidente
// Los usan los catalogos GET /api/incident-types y GET /api/resource-types
// Idempotente: cada ejecucion deja exactamente estos nombres y enlaces. Va despues de 01-decision-rules.cypher
// Las reglas conservan su propiedad incidentType, que es la que usan las consultas de recomendacion

CREATE CONSTRAINT incident_type_code_unique IF NOT EXISTS
FOR (it:IncidentType) REQUIRE it.code IS UNIQUE;

// Tipos de incidente: nombre y escala en el nodo, no repetidos en cada regla
UNWIND [
  {code: 'FOREST_FIRE', name: 'Incendio forestal', scale: 'IGP'},
  {code: 'STRUCTURE_FIRE', name: 'Incendio estructural', scale: 'Nivel'}
] AS t
MERGE (it:IncidentType {code: t.code})
SET it.name = t.name,
    it.scale = t.scale;

// Cada regla, enlazada solo con el tipo de su propiedad incidentType
MATCH (r:DecisionRule)-[old:APPLIES_TO]->(it:IncidentType)
WHERE it.code <> r.incidentType
DELETE old;

MATCH (r:DecisionRule)
MATCH (it:IncidentType {code: r.incidentType})
MERGE (r)-[:APPLIES_TO]->(it);

// Tipos de recurso: el codigo sigue en name (su identificador) y el nombre en espanol va en displayName
UNWIND [
  {code: 'AERIAL_LADDER', name: 'Autoescala'},
  {code: 'AERIAL_UNIT', name: 'Medio aéreo'},
  {code: 'ALL_TERRAIN_VEHICLE', name: 'Vehículo todoterreno'},
  {code: 'COMMAND_UNIT', name: 'Vehículo de mando'},
  {code: 'EQUIPMENT', name: 'Equipo de apoyo'},
  {code: 'FOREST_ENGINE', name: 'Autobomba forestal'},
  {code: 'HAZMAT_UNIT', name: 'Unidad de riesgo químico'},
  {code: 'LOGISTICS_UNIT', name: 'Apoyo logístico'},
  {code: 'MEDICAL_UNIT', name: 'Unidad medicalizada'},
  {code: 'PERSONNEL_CARRIER', name: 'Vehículo de personal'},
  {code: 'RESCUE_UNIT', name: 'Unidad de rescate'},
  {code: 'RURAL_ENGINE', name: 'Autobomba rural'},
  {code: 'URBAN_ENGINE', name: 'Autobomba urbana'},
  {code: 'WATER_TENDER', name: 'Autobomba nodriza'}
] AS t
MERGE (rt:ResourceType {name: t.code})
SET rt.displayName = t.name;
