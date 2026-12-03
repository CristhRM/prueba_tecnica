# Incidente del 30-oct-2026 — el extracto saturó la BD y tumbó las transferencias

## Resumen
Entre 12:03 y 12:17 entre el 11 % y el 19 % de los POST `/v1/transferencias` respondió 503 `sin_conexion_bd`.
Operaciones cerró el incidente como "latencia de la RPI y pico de quincena". **Ese diagnóstico es incorrecto.** La causa
raíz fue un cliente (ERP del NIT 900488123-4) que descargaba el extracto del mes completo cada 5 minutos con paginación
OFFSET sobre una cuenta de recaudo de 1,1 M de movimientos, en el mismo pool de conexiones que las transferencias.

## Cronología relevante
| Hora | Evento (línea del log) |
|---|---|
| 12:00–12:02 | `erp-conciliador` pide página 120 → 410 → 880 (380 ms → 1,2 s → 2,95 s); temporales de BD +2 → +19 (l.3, 5, 8, 9) |
| 12:03:00 | CPU 96 %, pool 60/60, temporales 1,9 GB (l.13) |
| 12:03:05 | Hikari: 60 activas, 37 en espera; primer 503 por `sin_conexion_bd` (l.14–15) |
| 12:07:41 | Autoescalado 1→3 réplicas (l.26) → conexiones 55 → 171/200, CPU 99 % (l.27) |
| 12:17:05 | El gateway bloquea el UA `erp-conciliador/2.1` → CPU 52 %, conexiones 31, p95 POST 0,8 s (l.35–38) |
| 12:19:10 | Ticket: el ERP baja el extracto del mes cada 5 min desde el 28-oct (l.39) |

## Causa raíz
1. **OFFSET profundo con índice inadecuado.** La consulta (l.10) es
   `WHERE cuenta_id=$1 AND fecha_contable BETWEEN … ORDER BY fecha_contable DESC OFFSET 44000 LIMIT 50`.
   El plan (l.11) usa `ix_mov_cuenta` (solo `cuenta_id`), lee las **1.104.233 filas** de la cuenta y las ordena con
   *external merge* a disco (182 MB; 412 MB en l.31). OFFSET obliga a producir y descartar las 44.000–89.500 filas
   previas, por eso la latencia crece linealmente con la página (380 ms → 5,9 s) y los temporales se acumulan (1,9 GB).
   Cada petición cuesta O(N) en CPU, E/S y disco, no O(página).
2. **Pool compartido.** Extracto y transferencias usan el mismo pool de 60 conexiones (`pool_servicio`). Cada consulta
   lenta retiene una conexión varios segundos; con una descarga paginada continua el pool llega a 60/60 (l.13). Los POST
   esperan 2 s por una conexión y fallan con 503 (l.14–17, 28). **La falla de las transferencias es daño colateral** de un
   endpoint de lectura.
3. **Sin límite de consulta ni de tasa.** No había `statement_timeout` ni límite por cliente: nada cortaba una consulta
   que pasó de 400 ms a 6 s, y un solo UA monopolizaba la BD.

## Hipótesis descartadas
| Hipótesis | Evidencia en contra |
|---|---|
| **La RPI es lenta** (alerta l.24, cierre l.40) | `rpi_p95` = 2,3 / 2,4 / 2,2 s (l.20, 29, 32): es **su línea base** (p95 2,4 s en el enunciado). La alerta tiene umbral de 2 s, por debajo del p95 normal: dispara siempre. Los POST fallidos (l.15, 17, 28) murieron en ~2,00 s **esperando conexión a la BD**, antes de llamar a la RPI; l.16 muestra a la RPI aceptando en 2,14 s. Tras bloquear al ERP la RPI no cambió (l.37: 590 ms) y todo se normalizó. |
| **Pico de quincena** | Las transferencias de l.02 y l.06 (612/702 ms) están sanas con carga normal; el único tráfico anómalo es el UA del ERP. Con el bloqueo (l.35) todo se recupera sin reducir las transferencias. |
| **GC / JVM** | Pausas de 310–420 ms (l.07, 19) esporádicas; no explican 2 s de espera por conexión ni el 99 % de CPU **de la BD**. |
| **Falta de capacidad del servicio** | El autoescalado 1→3 (l.26) **empeoró** el cuadro: 3 réplicas × 60 conexiones → 171/200 conexiones de BD y CPU 99 %, 5xx 11 % → 19 % (l.27–29). El cuello es la BD, no la CPU del servicio. |
| **Reinicio escalonado** (l.33) | No cambió nada: a 12:16 seguía 60/60 (l.34). Solo el bloqueo del cliente lo resolvió. |
| **Reintentos del canal** | l.23 muestra una llave repetida con la primera en curso: es consecuencia (timeout de 3 s) y destapa un problema real aparte (ver "Hallazgos adicionales"), pero no genera la carga. |

## Por qué escalar instancias no ayudó
Cada réplica añade su pool y, con él, más consultas O(N) simultáneas contra la **misma** BD ya saturada
(CPU 97 %, espera de E/S 34 %). Escalar al cliente de un recurso saturado lo satura más. Solo ayuda reducir el trabajo por
consulta o aislar recursos.

## Corrección implementada (visible en el código)
| Cambio | Dónde |
|---|---|
| **Keyset en lugar de OFFSET**: `WHERE (fecha_contable, id) < (:cursor) ORDER BY fecha_contable DESC, id DESC LIMIT n+1`; costo O(página), sin ordenar ni descartar filas | `MovimientoR2dbcRepository` |
| **Índice a medida** `(cuenta_id, fecha_contable DESC, id DESC)`: entrega filas ya ordenadas y se detiene en LIMIT (sin Sort ni temporales) | `schema.sql`, `ix_mov_cuenta_fecha_id` |
| **Pool de lectura separado** (10 conexiones, adquisición 500 ms, `statement_timeout` 2 s) del de escritura (30): el extracto ya no puede dejar sin conexiones a las transferencias | `R2dbcConfig`, `application.yml` |
| **Falla rápida y explícita** del extracto: pool agotado o consulta > 2 s → 503 con `Retry-After`; nunca arrastra a POST | `LecturaNoDisponibleException`, `ManejadorErrores` |
| **Límite de página** (máx. 200) y cursor opaco | `ConsultarMovimientosUseCase` |
| **Timeouts del pool de escritura** (lock 5 s / statement 10 s) y transacción corta sin llamadas externas | `R2dbcConfig`, `CrearTransferenciaUseCase` |

## Medición (`gradlew performanceTest`, PostgreSQL 16, 1,2 M de movimientos en una cuenta de recaudo)
| Prueba | Resultado |
|---|---|
| Keyset: 100 páginas de 200 siguiendo el cursor (HTTP completo, incluye JWT) | **p50 12 ms · p95 35 ms** · máx. 390 ms (arranque en frío). Objetivo < 300 ms ✔ |
| `EXPLAIN ANALYZE` de una página a mitad del mes | *Index Only Scan* `ix_mov_cuenta_fecha_id`, 201 filas, ~100 buffers, **0,21 ms**, sin Sort |
| Contraste: `OFFSET 1.000.000 LIMIT 200` incluso **con** el índice nuevo | 302 ms y creciente con el offset; con el índice antiguo y sort a disco fueron segundos (l.09–30) |

Con keyset el costo por página es constante sin importar la profundidad: el ERP puede descargar el mes completo sin
afectar a las transferencias. (Medición en contenedor local; es un presupuesto de regresión, no un benchmark de producción.)

## Decisión de arquitectura: propuesta de Canales (réplica con caché de 5 min, o servicio propio)
**Recomendación: no adoptar ninguna de las dos ahora.** Mantener el extracto en este servicio con keyset, pool de lectura
aislado y límite de tasa en el gateway.
- **Caché de 5 min: rechazada.** El extracto es dato contable; mostrar saldos de hace 5 min genera reclamos y
  conciliaciones erróneas (justo el caso del ERP). Además no habría resuelto el incidente: el ERP consulta cada 5 min, así
  que la caché expiraría en cada ciclo.
- **Réplica de lectura:** válida más adelante si el volumen lo exige; el código ya lo soporta (`DB_HOST_LECTURA`).
  Trade-offs: rezago de replicación (el cliente no vería su movimiento recién hecho) y costo operativo. Con p95 medido de
  35 ms no se justifica hoy.
- **Servicio propio: rechazada por ahora.** El problema era aislamiento de recursos, que se resuelve con un pool separado
  en el mismo proceso. Un servicio nuevo añade despliegue, contrato y observabilidad sin ganancia medible (YAGNI).
- **Complemento recomendado fuera de este código:** *rate limit* por cliente en el gateway (p. ej. 10 req/s por UA/NIT) y un
  canal de exportación masiva (archivo diario) para el ERP.

## Hallazgos adicionales en los logs
- **l.16:** la RPI se invocaba con una conexión de BD retenida. Corregido: la transacción de débito es corta y **la llamada a
  la RPI ocurre sin conexión abierta**.
- **l.23:** llave repetida mientras la primera seguía en curso. Corregido con la tabla `idempotencia` (PK
  `(cuenta_origen, llave)`): el reintento recibe el estado existente en vez de reprocesar (`ConcurrenciaIT`).
- **l.24:** alerta "RPI latencia alta" con umbral de 2 s < p95 de 2,4 s: ruido permanente que oculta incidentes reales.
  Cambiar a p99 > 10 s o tasa de timeouts/errores.

## Acciones preventivas pendientes (operación)
1. Alertas por saturación del pool (`en_espera > 0` sostenido), `archivos_temporales`, CPU de BD y latencia del extracto.
2. Rate limiting por UA/cliente en el gateway; avisar al cliente del ERP y ofrecerle exportación masiva.
3. Revisar el umbral de la alerta de la RPI y la práctica de autoescalar sin verificar el cuello de botella.
4. Reabrir el ticket cerrado como "latencia de la RPI" con este postmortem.
