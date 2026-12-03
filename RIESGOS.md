# Riesgos técnicos

Escala: probabilidad e impacto en Baja / Media / Alta.

| # | Riesgo | Prob. | Impacto | Mitigación | Estado |
|---|---|---|---|---|---|
| R1 | **Duplicar un pago** en la RPI (reintento del canal, timeout, reenvío del job) | Media | Alta | Llave de idempotencia `(cuenta_origen, llave)` con huella del cuerpo; `referencia` única por transferencia (409 `RPI-DUP` adopta el resultado original); el job **nunca reenvía**, solo consulta | Mitigado, probado |
| R2 | **Doble gasto** por peticiones simultáneas en la misma cuenta | Media | Alta | `SELECT … FOR UPDATE` sobre la cuenta en transacción corta + `CHECK saldo_disponible >= 0` como red de seguridad | Mitigado, `ConcurrenciaIT` |
| R3 | **Falso rechazo** por timeout corto de la RPI (p99 9 s; 0,4 % > 10 s y 71 % de ellos terminaba ACEPTADO) | Alta | Alta | Timeout de pago 12 s en el cliente; el canal no espera más de 2,5 s y ve RECIBIDA; timeout/503/circuito abierto → EN_VERIFICACION, jamás RECHAZADA; solo la RPI rechaza | Mitigado |
| R4 | **Saldo bloqueado en limbo**: pago EN_VERIFICACION que nunca se resuelve | Media | Alta | Job de verificación por referencia; 404 ≥ 30 min → reverso; reclamo con `SKIP LOCKED` + lease (varias instancias, sin doble trabajo); índice parcial de pendientes | Mitigado |
| R5 | **Reverso prematuro**: la RPI procesa tarde un pago que ya se reversó (404 por rezago) | Baja | Alta | Ventana de 30 min contada desde la creación; reverso idempotente por estado; si la RPI luego aceptara, se detecta en conciliación (ver "No cubierto") | Parcial |
| R6 | **Saturación de BD por consultas pesadas** (incidente del 30-oct) | Media | Alta | Keyset + índice a medida; pool de lectura aislado con `statement_timeout` 2 s; límite de página 200 | Mitigado, medido |
| R7 | **Cliente abusivo** descarga masiva continua | Alta | Media | Límite de página; falla rápida 503 + `Retry-After` en el pool de lectura. Falta rate limit por cliente en el gateway | Parcial (requiere gateway) |
| R8 | **Circuito de la RPI abierto** deja todas las transferencias EN_VERIFICACION | Media | Media | Ventana 20 / mínimo 10 / 50 % / 15 s abierto; las transferencias no se pierden, se resuelven por consulta; alerta sobre el estado del circuito | Mitigado; alerta pendiente |
| R9 | **Fuga de datos sensibles** (documento/cuenta destino en logs o respuestas) | Media | Alta | Solo `XXXX1234` en respuestas, logs y auditoría; documento y cuenta destino cifrados con AES-256-GCM; secretos solo por variables de entorno | Mitigado, probado |
| R10 | **Secreto JWT o clave de datos débil / filtrada / rotación** | Media | Alta | `JWT_SECRET` ≥ 32 chars validado al arrancar; HS256 fijo (sin `alg` flexible); validación de `sub` y `exp`. Falta rotación de claves (un solo `DATA_KEY`) | Parcial |
| R11 | **Acceso a cuentas ajenas** | Media | Alta | Titularidad validada en cada caso de uso; cuenta ajena o inexistente → 403 (sin revelar existencia), transferencia ajena → 404 | Mitigado, probado |
| R12 | **Caída de PostgreSQL / pool de escritura agotado** | Baja | Alta | Timeout de adquisición 2 s → 503 rápido; pool dimensionado (30) por instancia; el canal reintenta con la misma llave sin riesgo | Mitigado |
| R13 | **Deadlocks** entre transferencias y cuentas | Baja | Media | Orden fijo de bloqueo (transferencia → cuenta), una sola cuenta por transacción, `lock_timeout` 5 s | Mitigado |
| R14 | **Instancia cae a mitad del flujo** (tras el débito, antes de llamar a la RPI) | Media | Alta | La transferencia queda RECIBIDA persistida; el barrido de pendientes la retoma por consulta a la RPI (si 404 pasada la ventana se reversa). Nunca se reenvía a ciegas | Mitigado |
| R15 | **Crecimiento de `movimientos`** (~620.000 transferencias/día) | Alta | Media | Índice compuesto y keyset (costo constante); particionar por mes y archivar cuando supere el rango de consulta | Particionado pendiente |
| R16 | **Reloj**: cambio de día/mes para el tope diario y el acumulado GMF | Media | Media | `Clock` inyectable, zona America/Bogota, reinicio de acumulados por día/mes en el dominio; probado con reloj mutable | Mitigado |
| R17 | **Esquema gestionado por `schema.sql` al arrancar** (sin migraciones versionadas) | Media | Media | Aceptado por alcance de la prueba (`CREATE … IF NOT EXISTS`); en producción, Flyway/Liquibase ejecutado en el pipeline | Deuda aceptada |
| R18 | **Simulador/contrato divergente de la RPI real** | Media | Media | Pact del consumidor como contrato versionado para verificar contra la RPI real | Mitigado (falta verificación del proveedor) |

## No cubierto (explícito)
- Conciliación contable diaria contra la RPI (detectaría R5 y pagos aceptados tardíamente tras un reverso).
- Rate limiting por cliente (responsabilidad del gateway), alertas y dashboards definitivos.
- Rotación de claves de cifrado y JWT; verificación del lado proveedor del Pact.
