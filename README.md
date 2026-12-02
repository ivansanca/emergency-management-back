# emergency-management

Servicio de gestión de emergencias para Cantabria. Recibe incidentes (por REST o
por Kafka), los registra en un grafo Neo4j y recomienda qué recursos enviar
según unas reglas de decisión y las rutas por carretera entre municipios. El
sistema recomienda; la asignación y el cierre los decide un operador.

## Tecnologías

- Java 21 y Spring Boot 4
- Neo4j: municipios, carreteras, recursos, reglas e incidentes
- Kafka: entrada de eventos y notificaciones de salida
- Testcontainers para los tests de integración

## Requisitos

- JDK 21
- Docker con Docker Compose (para Kafka)
- Neo4j en `bolt://localhost:7687`, sin autenticación. No está incluido en el
  `docker-compose.yml`: hay que tenerlo instalado y arrancado aparte.

## Puesta en marcha

### 1. Levantar Kafka

```bash
docker compose up -d
```

| Servicio         | URL / puerto                                |
|------------------|---------------------------------------------|
| Kafka            | `localhost:9092`                            |
| Redpanda Console | http://localhost:8081 (para ver los topics) |

### 2. Cargar los datos en Neo4j

Copia los CSV de [`neo4j/data`](neo4j/data) a la carpeta `import` de Neo4j y
ejecuta los scripts de [`neo4j`](neo4j) en orden, desde Neo4j Browser o con
`cypher-shell -f`. Son idempotentes, así que se pueden volver a lanzar.

| Script                     | Contenido                                           |
|----------------------------|-----------------------------------------------------|
| `00-constraints.cypher`    | Restricciones de unicidad e índice espacial         |
| `01-decision-rules.cypher` | Reglas de decisión y tipos de recurso que requieren |
| `02-zones.cypher`          | Los 102 municipios (código INE y coordenadas)       |
| `03-roads.cypher`          | Carreteras entre municipios vecinos (km y minutos)  |
| `04-resources.cypher`      | Vehículos de los parques de bomberos                |
| `05-detections.cypher`     | Primera detección de los incidentes ya registrados  |
| `06-closed-at.cypher`      | Fecha de cierre aproximada de los ya cerrados       |

### 3. Arrancar la aplicación

```bash
./mvnw spring-boot:run
```

La aplicación escucha en http://localhost:8080 y crea los topics de Kafka al
arrancar. Para comprobar que está levantada: `GET /actuator/health`.

## API

| Método | Ruta                                         | Descripción                                             |
|--------|----------------------------------------------|---------------------------------------------------------|
| POST   | `/api/incidents`                             | Registra un incidente (lo publica en Kafka, responde 202) |
| POST   | `/api/incidents?confirmNew=true`             | Lo registra aunque haya un incidente abierto cerca      |
| POST   | `/api/incidents/{id}/detections`             | Añade un aviso al incidente (`{"latitude": …, "longitude": …}`) |
| GET    | `/api/incidents`                             | Lista de incidentes, con filtros y paginada (ver abajo) |
| GET    | `/api/incidents/{id}`                        | Detalle: el incidente, sus detecciones y sus asignaciones |
| GET    | `/api/incidents/{id}/recommendations`        | Recursos recomendados para el incidente                 |
| POST   | `/api/incidents/{id}/assignments`            | Asigna un recurso (`{"resourceId": "..."}`)             |
| PATCH  | `/api/incidents/{id}/severity`               | Cambia la gravedad (`{"severity": 2}`) y recalcula la recomendación |
| POST   | `/api/incidents/{id}/close`                  | Cierra el incidente y libera sus recursos               |
| POST   | `/api/resources`                             | Da de alta un recurso                                   |
| GET    | `/api/resources`                             | Recursos; filtros `zoneCode`, `type` y `available`      |
| GET    | `/api/zones`                                 | Municipios por orden alfabético                         |

Los errores se devuelven en formato Problem Details (RFC 9457).

La lista de incidentes admite los filtros `status` (`ACTIVE`, `CLOSED`),
`type`, `source` (`MANUAL`, `FIRMS`, `SENSOR`), `zoneCode` y un intervalo
`from`/`to` (ISO 8601, por ejemplo `2026-03-21T00:00:00Z`), que selecciona
los incidentes activos en algún momento del intervalo: los que empezaron antes
de `to` y no habían terminado antes de `from` (un incidente abierto no ha terminado; uno
cerrado termina al cerrarse, `closedAt`). Se ordena por la última detección, la
más reciente primero, y se pagina con `page` (desde 0) y `size` (20 por
defecto, como mucho 100). Ver [`http/consultas.http`](http/consultas.http).

Un alta con coordenadas cerca de un incidente abierto del mismo tipo (a menos
del radio de agrupación y dentro de la ventana de 24 h) no se registra: la API
responde 409 con ese incidente en el campo `nearbyIncident` (id, tipo,
gravedad, detecciones y distancia en metros) y el id del alta en `reportId`,
para reutilizarlo en la siguiente petición. El operador decide si es otra
emergencia, y repite el alta con `confirmNew=true`, o la misma, y añade su
aviso al incidente con `POST /api/incidents/{id}/detections`, que no notifica
nada ni cambia la gravedad. Ver [`http/alta-cercana.http`](http/alta-cercana.http).

La recomendación descuenta los recursos que el incidente ya tiene asignados (y
no liberados): cada uno cubre una sola necesidad de la regla y solo se
recomienda, o se informa como no cubierto, lo que falta. `ruleApplied` lo
indica por necesidad, por ejemplo `4 x FOREST_ENGINE/RURAL_ENGINE
(asignados: 3)`.

Ejemplo de incidente (la ubicación se indica con `zoneCode`, con coordenadas o
con ambos):

```bash
curl -X POST http://localhost:8080/api/incidents \
  -H "Content-Type: application/json" \
  -d '{"type": "FOREST_FIRE", "severity": 1, "zoneCode": "39075"}'
```

En [`http/ciclo-vida-incidente.http`](http/ciclo-vida-incidente.http) hay el
ciclo completo (recomendación, asignación, cambio de gravedad y cierre) listo para lanzar desde el
IDE.

### Gravedad

Los focos del satélite y las alarmas de sensores entran con la gravedad mínima
de su tipo: IGP 0 para `FOREST_FIRE` y nivel 1 para `STRUCTURE_FIRE`. Un satélite
o un sensor no pueden valorar la gravedad, así que la ajusta el operador con
`PATCH /api/incidents/{id}/severity`.

- **Validación.** La nueva gravedad tiene que ser una que podría tener un
  incidente nuevo de ese tipo: entre 0 y 4 y con una regla activa. Si no, da
  400. Da 404 si el incidente no existe y 409 si está cerrado.
- **Cambio y cierre a la vez.** El cambio toma el bloqueo del incidente antes de
  comprobar su estado, como asignar y cerrar. Si llegan a la vez un cambio y un
  cierre, se ejecutan uno detrás de otro.
- **Respuesta.** Devuelve el incidente y la recomendación para la nueva
  gravedad, que ya descuenta los recursos asignados. Tras confirmar el cambio,
  publica esa recomendación en `incident-recommendation`, con el mismo formato
  que al dar de alta.
- **Misma gravedad.** Si es la que ya tenía, responde 200 con `changed=false`
  y no cambia ni publica nada.

Ver [`http/ciclo-vida-incidente.http`](http/ciclo-vida-incidente.http).

## Topics de Kafka

| Topic                     | Uso                                                        |
|---------------------------|------------------------------------------------------------|
| `emergency-events`        | Entrada de detecciones automáticas (servicio de sensores)  |
| `emergency-events-dlt`    | Detecciones rechazadas (inválidas o que han agotado reintentos) |
| `emergency-events-manual` | Entrada de las altas del operador (`POST /api/incidents`)  |
| `emergency-events-manual-dlt` | Altas rechazadas                                       |
| `incident-created`        | Notificación: incidente registrado                         |
| `incident-recommendation` | Notificación: recomendación calculada                      |
| `resource-assigned`       | Notificación: recurso asignado                             |
| `incident-closed`         | Notificación: incidente cerrado                            |

Las altas del operador tienen su propio topic y su propio consumidor para que
nunca esperen detrás de miles de focos de satélite. Los dos consumidores
registran los incidentes de uno en uno (un bloqueo en Neo4j), así que un alta y
un foco del mismo incendio procesados a la vez no abren dos incidentes.

Las notificaciones usan la clave del incidente, así que las de un mismo
incidente llegan en orden.

## Tests

```bash
./mvnw verify
```

Ejecuta los tests unitarios y los de integración, que levantan Neo4j y Kafka con
Testcontainers (requiere Docker). El informe de cobertura de JaCoCo queda en
`target/site/jacoco/index.html`.
