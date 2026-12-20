# emergency-management

Servicio de gestión de emergencias para Cantabria. Recibe incidentes (por REST o
por Kafka), los registra en un grafo Neo4j y recomienda qué recursos enviar
según unas reglas de decisión y las rutas por carretera entre municipios. El
sistema recomienda; la asignación y el cierre los decide un operador.

## Tecnologías

- Java 21 y Spring Boot 4
- Neo4j: municipios, carreteras, recursos, reglas e incidentes
- Kafka: entrada de eventos y notificaciones de salida
- springdoc-openapi: contrato OpenAPI y Swagger UI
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
| `07-type-names.cypher`     | Tipos de incidente (nombre y escala) y nombres en español de los tipos de recurso |

En una base de datos que ya tiene cargados los anteriores, basta con ejecutar
`07-type-names.cypher`. Crea los nodos `IncidentType`, los enlaza con sus
reglas (`APPLIES_TO`) y añade `displayName` a los tipos de recurso. Sin él, la
API registra y recomienda igual, pero los catálogos salen vacíos.

### 3. Arrancar la aplicación

```bash
./mvnw spring-boot:run
```

La aplicación escucha en http://localhost:8080 y crea los topics de Kafka al
arrancar. Para comprobar que está levantada: `GET /actuator/health`.

## Documentación de la API (OpenAPI)

| Recurso     | URL                                    |
|-------------|----------------------------------------|
| Contrato    | http://localhost:8080/v3/api-docs      |
| Swagger UI  | http://localhost:8080/swagger-ui.html  |

Cada operación documenta solo los errores que puede devolver, todos en formato
Problem Details. Los enums (`IncidentStatus`, `IncidentSource`) son esquemas
con nombre y las fechas son `date-time`, para generar los tipos de la consola
con openapi-typescript:

```bash
npx openapi-typescript http://localhost:8080/v3/api-docs -o src/app/core/api/api.d.ts
```

`./mvnw verify` deja además el contrato en `target/openapi/api-docs.json`, por
si se quieren generar los tipos sin arrancar la aplicación.

## API

| Método | Ruta                                         | Descripción                                             |
|--------|----------------------------------------------|---------------------------------------------------------|
| POST   | `/api/incidents`                             | Registra un incidente (lo publica en Kafka, responde 202) |
| POST   | `/api/incidents?confirmNew=true`             | Lo registra aunque pueda ser el mismo que uno abierto   |
| POST   | `/api/incidents/{id}/detections`             | Añade un aviso al incidente (`{"latitude": …, "longitude": …}`) |
| GET    | `/api/incidents`                             | Lista de incidentes, con filtros y paginada (ver abajo) |
| GET    | `/api/incidents/{id}`                        | Detalle: el incidente, sus detecciones y sus asignaciones |
| GET    | `/api/incidents/{id}/recommendations`        | Recursos recomendados para el incidente                 |
| POST   | `/api/incidents/{id}/assignments`            | Asigna un recurso (`{"resourceId": "..."}`)             |
| POST   | `/api/incidents/{id}/assignments/{resourceId}/release` | Libera un recurso asignado sin cerrar el incidente |
| PATCH  | `/api/incidents/{id}/severity`               | Cambia la gravedad (`{"severity": 2}`) y recalcula la recomendación |
| POST   | `/api/incidents/{id}/close`                  | Cierra el incidente y libera sus recursos               |
| POST   | `/api/resources`                             | Da de alta un recurso                                   |
| GET    | `/api/resources`                             | Recursos; filtros `zoneCode`, `type` y `available`      |
| GET    | `/api/zones`                                 | Municipios por orden alfabético                         |
| GET    | `/api/incident-types`                        | Tipos de incidente con reglas activas: nombre, escala y niveles |
| GET    | `/api/resource-types`                        | Tipos de recurso: nombre en español y si son aéreos     |

Los errores se devuelven en formato Problem Details (RFC 9457).

La lista de incidentes admite los filtros `status` (`ACTIVE`, `CLOSED`),
`type`, `source` (`MANUAL`, `FIRMS`, `SENSOR`), `zoneCode` y un intervalo
`from`/`to` (ISO 8601, por ejemplo `2026-03-21T00:00:00Z`), que selecciona
los incidentes activos en algún momento del intervalo: los que empezaron antes
de `to` y no habían terminado antes de `from` (un incidente abierto no ha terminado; uno
cerrado termina al cerrarse, `closedAt`). Se pagina con `page` (desde 0) y
`size` (20 por defecto, como mucho 100). Ver [`http/consultas.http`](http/consultas.http).

El orden se elige con `sort=campo,asc` o `sort=campo,desc`. Sin `sort`, va por la
última detección, la más reciente primero (la pantalla de Situación cuenta con
ello). Los campos, en una lista cerrada:

| Campo               | Ordena por                                                     |
|---------------------|----------------------------------------------------------------|
| `severity`          | La posición del nivel en la escala de su tipo (ver abajo)      |
| `zoneName`          | El municipio, sin mayúsculas ni acentos y con la ñ tras la n   |
| `status`            | `ACTIVE` antes que `CLOSED` en ascendente                      |
| `detectionCount`    | Número de detecciones                                          |
| `assignedResources` | Recursos asignados ahora (sin los liberados)                   |
| `lastDetectedAt`    | Última detección                                               |
| `closedAt`          | Cierre                                                         |

- **Gravedad.** Cada tipo tiene su escala: los niveles de sus reglas activas
  (enlazadas con su `IncidentType`), entre 0 y 4, como los da
  `GET /api/incident-types`. Se ordena por la posición del nivel en esa escala,
  de 0 (el más bajo) a 1 (el más alto), así que IGP 0 va a la par que el nivel
  1 e IGP 3 que el nivel 4. Una gravedad fuera de su escala toma el extremo
  más cercano, y un tipo sin reglas no tiene posición.
- **Sin valor** (`closedAt` de los abiertos, un incidente sin municipio o sin
  posición de gravedad): al final, en las dos direcciones.
- **Empates:** por la última detección, la más reciente primero, y después por
  id, para que las páginas no repitan ni salten incidentes.
- **Seguridad:** el texto de `sort` nunca entra en la consulta. Se valida contra
  la lista y la consulta recibe el campo como parámetro. Un campo o una
  dirección que no estén en la lista dan 400. `source` no se puede ordenar: sus
  nombres en español no están en el grafo, y ordenar por el código no
  coincidiría con lo que ve el operador.

Un alta que puede ser el mismo incendio que un incidente abierto del mismo
tipo no se registra: la API responde 409 y el operador decide. La regla es
preguntar siempre que no se puede saber si es el mismo:

- **Por distancia** (`match: DISTANCE`): el alta tiene coordenadas y alguna
  detección del incidente está a menos del radio de agrupación de su tipo y
  dentro de la ventana de 24 h. Si hay varios, el más cercano.
- **Por municipio** (`match: ZONE`), si no hay ninguno por distancia y uno de
  los dos no tiene posición: mismo municipio y alguna detección dentro de la
  ventana. Un alta solo con municipio se compara con todos los incidentes de
  su municipio; un alta con coordenadas, solo con los que no tienen ninguna
  detección con posición (los demás ya se han medido). Si hay varios, el de
  detección más reciente.

El municipio de un alta con coordenadas es el que le asignará el registro: la
capital más cercana. Se calcula antes de responder, con el mismo método que usa
el registro. Los tipos sin radio de agrupación no se comprueban.

El 409 lleva el incidente en `nearbyIncident` (id, tipo, gravedad, origen,
detecciones, última detección, `match`, municipio en `zoneName` y
`distanceMeters`, que es `null` con `ZONE`) y el id del alta en `reportId`, para
reutilizarlo en la siguiente petición. El operador decide si es otra
emergencia, y repite el alta con `confirmNew=true`, o la misma, y añade su
aviso al incidente con `POST /api/incidents/{id}/detections`, que no notifica
nada ni cambia la gravedad; un aviso sin coordenadas se guarda como una
detección sin posición. Un alta reenviada que ya está registrada no recibe el
409 contra su propio incidente. Ver [`http/alta-cercana.http`](http/alta-cercana.http).

Un `zoneCode` que no existe se rechaza con un 400 («Ubicación desconocida: no
existe el municipio …») antes de publicar nada en Kafka, también con
`confirmNew=true`.

La recomendación descuenta los recursos que el incidente ya tiene asignados (y
no liberados): cada uno cubre una sola necesidad de la regla y solo se
recomienda, o se informa como no cubierto, lo que falta. `ruleApplied` lo
indica por necesidad, por ejemplo `4 x FOREST_ENGINE/RURAL_ENGINE
(asignados: 3)`.

`needs` da lo mismo de forma estructurada, una entrada por necesidad de la
regla: `resourceTypes` (los códigos de los tipos que la cubren), `quantity`
(cuántos pide la regla), `assigned` (cuántos tiene ya el incidente) y
`recommendations` (los recursos recomendados para lo que falta).
`recommendations` y `shortfalls` siguen igual que antes.

`surplus` lista los recursos asignados (y no liberados) que la regla ya no
cuenta en ninguna necesidad, con `resourceId`, `resourceType` (el código; la
consola lo traduce con el catálogo) y `assignedAt`. Un recurso sobra si su tipo
no está en la regla (el medio aéreo al bajar un incendio forestal de IGP 2 a
IGP 1) o si su necesidad ya está completa. Dentro de cada necesidad cuentan
primero los asignados antes, así que sobran los asignados más tarde. Es una
lista vacía si no sobra nada o si no hay regla aplicable. El sistema no libera
nada por su cuenta: avisa y el operador decide.

### Catálogo

`GET /api/incident-types` devuelve los tipos de incidente que tienen alguna
regla activa, con su nombre en español, el nombre de su escala (`IGP` o
`Nivel`) y los niveles válidos ordenados. Cada nivel lleva el nombre y la
descripción de la regla que se le aplica; una regla que cubre varios niveles
aparece en cada uno. `GET /api/resource-types` devuelve el código, el nombre en
español y si el tipo es aéreo. Los nombres salen del grafo
(`07-type-names.cypher`), no del código.

```bash
curl http://localhost:8080/api/incident-types
curl http://localhost:8080/api/resource-types
```

Ejemplo de incidente (la ubicación se indica con `zoneCode`, con coordenadas o
con ambos):

```bash
curl -X POST http://localhost:8080/api/incidents \
  -H "Content-Type: application/json" \
  -d '{"type": "FOREST_FIRE", "severity": 1, "zoneCode": "39075"}'
```

En [`http/ciclo-vida-incidente.http`](http/ciclo-vida-incidente.http) hay el
ciclo completo (recomendación, asignación, cambio de gravedad, liberación y
cierre) listo para lanzar desde el IDE.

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

### Liberar un recurso

Cerrar un incidente libera todos sus recursos a la vez. Para liberar uno solo,
por ejemplo uno que aparece en `surplus` tras bajar la gravedad:

```bash
curl -X POST http://localhost:8080/api/incidents/INCIDENT_ID/assignments/RESOURCE_ID/release
```

- **Qué hace.** Pone `releasedAt` en la relación `ASSIGNED_TO` y deja el
  recurso disponible. La relación no se borra: queda como historial, igual que
  al cerrar.
- **Respuesta.** 200 con el incidente, el recurso (id, nombre y tipo),
  `assignedAt`, `releasedAt` y la recomendación recalculada tras liberarlo. Si
  el recurso cubría una necesidad, la recomendación propone un sustituto.
- **Errores.** 404 si no existe el incidente o el recurso. 409 si el incidente
  está cerrado o si el recurso no está asignado ahora a ese incidente (también
  al liberarlo dos veces).
- **A la vez que otras operaciones.** Toma el bloqueo del incidente y del
  recurso antes de comprobar nada, en el mismo orden que la asignación, así que
  no se cruza con una asignación, un cambio de gravedad o un cierre del mismo
  incidente.
- **Notificación.** Tras confirmar la transacción se publica en
  `resource-released`. No se publica una recomendación nueva, igual que al
  asignar: va en la respuesta.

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
| `resource-released`       | Notificación: recurso liberado sin cerrar el incidente (recurso, tipo, `assignedAt` y `releasedAt`) |
| `incident-closed`         | Notificación: incidente cerrado                            |

Las altas del operador tienen su propio topic y su propio consumidor para que
nunca esperen detrás de miles de focos de satélite. Los dos consumidores
registran los incidentes de uno en uno (un bloqueo en Neo4j), así que un alta y
un foco del mismo incendio procesados a la vez no abren dos incidentes.

Las notificaciones usan la clave del incidente, así que las de un mismo
incidente llegan en orden.

Todas van en un sobre con `schemaVersion` (hoy 1). La versión sube cuando un
cambio rompe a los consumidores (quitar o renombrar un campo, o cambiar su
significado), no cuando solo se añaden campos, como `needs` y `surplus` en
`incident-recommendation`.

## Tests

```bash
./mvnw verify
```

Ejecuta los tests unitarios y los de integración, que levantan Neo4j y Kafka con
Testcontainers (requiere Docker). El informe de cobertura de JaCoCo queda en
`target/site/jacoco/index.html`.
