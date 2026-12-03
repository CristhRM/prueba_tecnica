# Registro de decisiones — DS-BE-20261119-9w9e
Inicio: 16:53 · Fin de la Parte 1: <completar> · Fin: <completar>

## Supuestos
| # | Supuesto | Por qué lo asumí | Qué cambiaría si es falso |
|---|---|---|---|
| S1 | El documento del titular de la cuenta propia se guarda en claro (`cuentas.titular_documento`) | El enunciado exige cifrar el documento **destino**; el titular es dato propio y se compara con `sub` del JWT en cada llamada | Cifrar con huella HMAC para comparar |
| S2 | El tope diario (50 M) cuenta el monto, no el GMF | El tope es de transferencias; el GMF es un cargo | Sumar monto+GMF al acumulado en `Cuenta` |
| S3 | Una cuenta ajena o inexistente devuelve 403, una transferencia ajena 404 | No revelar existencia de cuentas; el ID de transferencia es un UUID no enumerable | Unificar a 404 |
| S4 | La ventana de 30 min de 404 se cuenta desde `creada_en` | Es cuando se envió el pago a la RPI | Contarla desde la primera verificación |
| S5 | La llave de idempotencia es única por cuenta origen | Dos clientes distintos podrían reutilizar `k-1`; no deben colisionar | Llave global |
| S6 | POST responde siempre 202 y el estado final se consulta con GET | El canal corta a los 3 s y la RPI puede tardar > 10 s | 200/201 si se hiciera síncrono total |
| S7 | Un solo movimiento `REVERSO` por monto+GMF | Es un solo hecho contable y simplifica el extracto | Dos movimientos (débito y GMF) |
| S8 | Zona horaria de negocio America/Bogota para el día/mes contable | Datos y logs del enunciado están en hora de Bogotá | Parametrizar por cuenta |

## Decisiones
### D-01 Arquitectura hexagonal con DDD táctico mínimo
- **Tema:** arquitectura
- **Contexto:** reglas bancarias (GMF, tope, estados) que deben probarse sin BD ni red, e integraciones intercambiables.
- **Alternativas:** (a) capas Spring clásicas con entidades anémicas: más rápido, reglas dispersas en servicios; (b) hexagonal completa con CQRS/eventos: prohibido por sobreingeniería.
- **Decisión:** `domain` (Cuenta, Transferencia, Movimiento con comportamiento), `application` (5 casos de uso + puertos `RpiPort`, `CifradorPort`, `UnidadDeTrabajo`), `infrastructure`. Interfaces de repositorio en `domain.repository`.
- **Por qué:** las reglas críticas (tope, GMF, transiciones) viven y se prueban en el dominio (`CuentaTest`, `TransferenciaTest`) sin infraestructura.
- **Consecuencias:** algo más de archivos que un CRUD; a cambio, cambiar la RPI o la BD no toca las reglas.
- **Dónde se ve:** paquetes de `com.baf.transferencias`.

### D-02 Sin `Dinero`, sin `domain.service`, pocos value objects
- **Tema:** diseño
- **Contexto:** el enunciado sugiere VO "solo si aportan".
- **Alternativas:** `Dinero`, `CuentaId`, `TransferenciaId`, `ReferenciaRpi`, `IdempotencyKey` como tipos; o `BigDecimal`/`String`/`UUID` primitivos.
- **Decisión:** solo `DocumentoCliente` (normaliza y compara el `sub`) y `Enmascarado` (utilidad de ocultamiento); `BigDecimal` con escala 2 centralizada en `Cuenta`.
- **Por qué:** un `Dinero` sin multi-moneda ni operaciones propias solo agregaría conversiones; ninguna regla vive en un servicio de dominio que no encaje en `Cuenta` o `Transferencia`.
- **Consecuencias:** riesgo de mezclar `String`s de IDs; aceptado por el tamaño del modelo. Si aparece otra moneda, se introduce `Dinero`.
- **Dónde se ve:** `domain/valueobject`.

### D-03 Concurrencia: bloqueo pesimista `SELECT … FOR UPDATE` en transacción corta
- **Tema:** datos
- **Contexto:** no duplicar ni perder débitos ante peticiones simultáneas; hay una cuenta de recaudo con alta contención.
- **Alternativas:** (a) optimista con `version`: bajo contención alta genera ráfagas de reintentos y falsos fallos; (b) `UPDATE … SET saldo = saldo - :x WHERE saldo >= :x` atómico: no soporta bien las reglas del dominio (tope diario, acumulado GMF exento, movimientos); (c) bloqueo pesimista de la fila.
- **Decisión:** `FOR UPDATE` sobre la fila de la cuenta, la regla se evalúa en `Cuenta` y se persiste débito, GMF y movimientos en la misma transacción corta (sin llamadas externas). `CHECK saldo_disponible >= 0` como red de seguridad. `lock_timeout` 5 s.
- **Por qué:** serializa por cuenta (no globalmente), mantiene las reglas en el dominio y es fácil de razonar. `ConcurrenciaIT`: 20 débitos paralelos → exactamente 9 aceptados.
- **Consecuencias:** las operaciones de una misma cuenta se serializan (ms por transacción). El throughput de una cuenta caliente está acotado por la duración de la transacción; aceptable dado el volumen.
- **Dónde se ve:** `CuentaR2dbcRepository.buscarPorIdParaActualizar`, `UnidadDeTrabajoR2dbc`, `CrearTransferenciaUseCase`.

### D-04 Idempotencia con tabla propia, PK `(cuenta_origen, llave)` y huella del cuerpo
- **Tema:** datos
- **Contexto:** el canal reintenta hasta 2 veces con la misma llave a los 3 s, con varias instancias.
- **Alternativas:** caché en memoria/Redis (no durable, no compartido entre instancias sin infraestructura nueva); `UNIQUE` en la propia `transferencias` (no distingue cuerpos distintos ni guarda estados parciales); tabla dedicada.
- **Decisión:** `idempotencia` con PK compuesta, huella HMAC del cuerpo y FK diferida hacia `transferencias`. Mismo cuerpo → mismo recurso/estado actual; cuerpo distinto → 422. La inserción y el débito van en la **misma** transacción: o existen ambos o ninguno.
- **Por qué:** la PK resuelve la carrera entre instancias en la BD (la segunda espera/choca y devuelve lo existente); `ConcurrenciaIT`: misma llave ×10 → 1 débito.
- **Consecuencias:** una tabla más. 400/403 no consumen la llave; los rechazos de negocio sí (replay idéntico).
- **Dónde se ve:** `IdempotenciaR2dbcRepository`, `schema.sql`.

### D-05 Timeouts de la RPI: pago 12 s, consulta 5 s, conexión 1 s; el canal espera 2,5 s
- **Tema:** operación
- **Contexto:** RPI p95 2,4 s, p99 9 s, 0,4 % > 10 s (71 % de esos terminaba ACEPTADO). El canal corta a los 3 s.
- **Alternativas:** timeout de 3 s (alineado al canal): rechazaría o dejaría en duda ~el 5 % de pagos que sí se procesan (falsos negativos); timeout de 30 s: retiene recursos sin ganar mucho.
- **Decisión:** timeout de pago 12 s (cubre p99 y casi toda la cola). La llamada a la RPI se **desacopla** de la petición HTTP: el canal espera hasta 2,5 s (< 3 s) y, si no hay resultado, recibe la transferencia `RECIBIDA`/`EN_VERIFICACION`; el resultado se resuelve en segundo plano. Un timeout nunca implica RECHAZADA.
- **Por qué:** cumple el p99 < 3 s del POST sin perder resultados de la cola larga.
- **Consecuencias:** el estado final puede llegar después (GET). Si la instancia muere, el barrido retoma la transferencia pendiente.
- **Dónde se ve:** `RpiHttpClient`, `CrearTransferenciaUseCase`.

### D-06 Resilience4j: Retry(CircuitBreaker(Timeout)) solo para 503 `RPI-NR`
- **Tema:** patrón
- **Contexto:** 503 significa "la RPI no recibió el pago; puede reenviarse"; un timeout es ambiguo (pudo procesarse).
- **Alternativas:** reintentar todo (riesgo de duplicado ante timeout); no reintentar nada (pierde la recuperación barata del 503); bulkhead/rate limiter (innecesarios).
- **Decisión:** reintento de 2 intentos solo en 503 `RPI-NR` (300 ms); circuito (ventana 20, mínimo 10, 50 %, 15 s abierto) compartido; 409 `RPI-DUP` adopta `resultado_original`; 401 se registra como ERROR y se trata como desconocido; todo fallo → desconocido → EN_VERIFICACION y consulta por referencia. La misma `referencia` en cada reintento hace seguro el reenvío (409 si la RPI ya lo tenía).
- **Por qué:** reintentar solo donde es seguro y verificar (no reenviar) donde hay duda.
- **Consecuencias:** circuito abierto retrasa resultados, no los pierde.
- **Dónde se ve:** `RpiHttpClient`, `RpiContractTest`, `TransferenciaApiIT`.

### D-07 Verificación: job con reclamo `SKIP LOCKED` + lease, nunca reenvía
- **Tema:** operación
- **Contexto:** varias instancias, pendientes que deben resolverse y 404 con ventana de 30 min.
- **Alternativas:** ShedLock/Quartz (dependencia nueva), cola de mensajes (infraestructura nueva), `@Scheduled` sin coordinación (trabajo duplicado).
- **Decisión:** `@Scheduled` cada 10 s; `UPDATE … WHERE id IN (SELECT … FOR UPDATE SKIP LOCKED) RETURNING` toma lotes de 50 con un lease de 60 s. 404 < 30 min → sigue EN_VERIFICACION; ≥ 30 min → reverso. Primera verificación 15 s después de un 503/timeout. Índice parcial sobre pendientes.
- **Por qué:** coordinación mínima usando la BD que ya existe. Reenviar un pago por duda arriesga duplicarlo.
- **Consecuencias:** si una instancia cae, el lease expira y otra retoma.
- **Dónde se ve:** `VerificacionScheduler`, `VerificarTransferenciaPendienteUseCase`, `TransferenciaR2dbcRepository`.

### D-08 Extracto con keyset pagination
- **Tema:** rendimiento
- **Contexto:** cuentas de recaudo con > 1 M de movimientos y p95 < 300 ms; causa del incidente.
- **Alternativas:** OFFSET (O(N), degrada con la página); cursor de BD (`DECLARE CURSOR`, mantiene transacción/conexión abierta: peor para el pool); keyset.
- **Decisión:** keyset `(fecha_contable, id) < cursor` con cursor opaco, `limite` ≤ 200, índice `(cuenta_id, fecha_contable DESC, id DESC)`.
- **Por qué:** costo constante por página, sin Sort; medido p95 35 ms sobre 1,2 M de filas.
- **Consecuencias:** no hay salto a "página N" (aceptable para exportación/scroll). El cursor requiere orden estable (por eso el `id` de desempate).
- **Dónde se ve:** `MovimientoR2dbcRepository`, `MovimientosPerformanceTest`.

### D-09 Dos pools R2DBC (escritura y lectura) con timeouts distintos
- **Tema:** rendimiento / operación
- **Contexto:** el incidente: lecturas pesadas agotaron el pool compartido y tumbaron las transferencias.
- **Alternativas:** pool único (el problema original); servicio separado o réplica con caché (ver D-10); pool de lectura aislado en el mismo servicio.
- **Decisión:** escritura 30 conexiones / acquire 2 s / `statement_timeout` 10 s; lectura 10 / 500 ms / 2 s; las fallas de lectura → 503 + `Retry-After`.
- **Por qué:** aislamiento de recursos estructural, sin infraestructura nueva. `DB_HOST_LECTURA` permite apuntar a una réplica sin cambiar código.
- **Consecuencias:** dimensionar dos pools; las conexiones totales por instancia son 40.
- **Dónde se ve:** `R2dbcConfig`, `application.yml`.

### D-10 Recomendación sobre réplica+caché 5 min / servicio propio para el extracto
- **Tema:** arquitectura
- **Contexto:** propuesta de Canales tras el incidente.
- **Alternativas:** réplica + caché 5 min; servicio propio; mantener con keyset + pool aislado.
- **Decisión:** mantener en este servicio (D-08, D-09) + rate limit en el gateway. Detalle en `INCIDENTE.md`.
- **Por qué:** caché de 5 min muestra saldos obsoletos y habría expirado en cada ciclo del ERP; un servicio nuevo no resuelve nada que el pool aislado no resuelva ya.
- **Consecuencias:** si el volumen de lectura crece, la réplica es el siguiente paso, ya soportado por configuración.

### D-11 Seguridad: JWT HS256 + cifrado AES-256-GCM + huella HMAC
- **Tema:** seguridad
- **Contexto:** sub = documento del cliente; documento y cuenta destino no pueden guardarse ni mostrarse completos.
- **Alternativas:** JWT RS256 (el gateway entrega HS256); cifrado a nivel de columna con pgcrypto (clave viaja en SQL/logs de BD); AES-GCM en la aplicación.
- **Decisión:** `NimbusReactiveJwtDecoder` fijado a HS256 (rechaza otros algoritmos) con validación de `sub`/`exp`; AES-256-GCM con nonce aleatorio por valor; clave y secretos por variables de entorno, validados al arrancar; columna de máscara `XXXX1234` para respuestas y logs.
- **Por qué:** cifrado autenticado, sin exponer claves a la BD, el enmascarado es una columna propia (no hay que descifrar para mostrar).
- **Consecuencias:** sin rotación de claves (riesgo R10). Se descifra únicamente para enviar a la RPI, que exige datos completos.
- **Dónde se ve:** `SecurityConfig`, `AesGcmCifrador`, `Enmascarado`.

### D-12 Enmascarado en respuestas, logs y auditoría
- **Tema:** seguridad
- **Decisión:** `Enmascarado.ultimos4` se usa en toda salida (DTOs, logs de RPI como `RPI pago XXXXabcd`). La tabla guarda solo máscara + cifrado; `movimientos` no contiene datos del destino.
- **Alternativas descartadas:** filtro global de logs por regex (frágil); loguear el cuerpo para depurar (viola la política).
- **Por qué:** no generar el dato sensible en lugar de intentar limpiarlo después.

### D-13 Esquema por `schema.sql` al arrancar en vez de Flyway
- **Tema:** operación
- **Contexto:** `docker compose up` debe funcionar con un comando; solo 4 tablas.
- **Alternativas:** Flyway (versionado, pero añade dependencia JDBC junto a R2DBC); `schema.sql` idempotente.
- **Decisión:** `ConnectionFactoryInitializer` ejecuta `schema.sql` (`IF NOT EXISTS`) y `data.sql` (`ON CONFLICT DO NOTHING`).
- **Por qué:** mínimo para la prueba. Deuda reconocida (R17): en producción se usa migración versionada en el pipeline y los datos de ejemplo no se cargan.

### D-14 R2DBC `DatabaseClient` + SQL explícito, sin Spring Data R2DBC
- **Tema:** stack
- **Alternativas:** Spring Data R2DBC (repositorios derivados): menos código pero oculta SQL; el bloqueo `FOR UPDATE`, el keyset y el `SKIP LOCKED` necesitan control exacto.
- **Decisión:** `DatabaseClient` con SQL visible en cada repositorio; transacciones con `TransactionalOperator`.
- **Consecuencias:** más código manual de mapeo, a cambio de SQL auditable y predecible.

### D-15 Pruebas: PostgreSQL real con Testcontainers, WireMock y Pact
- **Tema:** pruebas
- **Alternativas:** H2/R2DBC en memoria (no reproduce `FOR UPDATE`, `SKIP LOCKED` ni los planes); mocks de repositorios (no prueban la concurrencia).
- **Decisión:** dominio con pruebas unitarias; persistencia, API, concurrencia y resiliencia contra PostgreSQL real + RPI simulada con WireMock (503, 404, 409, demora de 11 s); Pact del consumidor para el contrato; rendimiento como prueba etiquetada aparte.
- **Probado:** 12 solicitudes del enunciado, GMF/tope/saldo, transiciones, idempotencia, concurrencia (20 débitos, misma llave ×10), 401/403/422, cifrado, 503/timeout/404 (< y ≥ 30 min), RECHAZADO con reverso, keyset sin repetir ni perder filas, p95 con 1,2 M de filas.
- **No probado y por qué:** verificación del Pact del lado proveedor (no tenemos la RPI real); caída de la instancia en pleno vuelo (cubierta por diseño, no por una prueba automatizada); carga sostenida de POST con varias instancias (requiere entorno dedicado); rotación de claves (no implementada).

### D-16 Lo que decidí NO hacer
- CQRS, eventos, sagas, colas, Redis, microservicios, Resilience4j bulkhead/rate-limiter, builders y factories: ningún requisito los necesita.
- Reenviar el pago desde el job: riesgo de duplicado; el job solo consulta.
- Caché del extracto: dato contable.

## Lo que dejé fuera y por qué
- Migraciones versionadas, rotación de claves, rate limit por cliente y métricas/alertas definitivas: operación, fuera del alcance de la prueba (ver `RIESGOS.md`).
- Conciliación diaria contra la RPI (detecta el reverso prematuro R5).
- Particionado de `movimientos` por mes.

## Si tuviera más tiempo
1. Verificación del Pact del lado proveedor y prueba de carga del POST con varias instancias.
2. Flyway + particionado mensual de `movimientos` + archivado.
3. Métricas Micrometer (estado del circuito, transferencias EN_VERIFICACION, espera del pool) y dashboards.
4. Rotación de claves (key id en el valor cifrado) y rate limit por cliente.
5. Conciliación diaria contra la RPI.
