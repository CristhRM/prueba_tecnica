# ARQUITECTURA — Servicio de transferencias salientes BAF

Análisis previo al código. Las decisiones puntuales (con alternativas) están en `DECISIONES.md`; aquí está el razonamiento de conjunto.

## 1. Dominio y reglas de negocio

| Regla | Origen | Cómo se aplica |
|---|---|---|
| GMF = 4×1000 sobre el débito, redondeo HALF_UP al peso | glosario | `Cuenta.calcularGmf` |
| Cuenta exenta: GMF solo sobre la parte que excede 17,5 M acumulados en el mes | glosario | `base = clamp(acumulado + monto − 17,5M, 0, monto)` |
| Ningún débito (incluido GMF) deja saldo < 0 | glosario | `validarDebito` (monto + GMF ≤ saldo) + `CHECK saldo_disponible >= 0` |
| Tope diario sobre el valor transferido (no incluye GMF) | glosario | acumulado del día Bogotá en la cuenta; 50 M + 0 = tope → válido |
| Cuenta bloqueada no debita | glosario | `CUENTA_BLOQUEADA` |
| Solo el titular opera/consulta | §6 | `sub` del JWT == `titular_documento`; si no, 403 |
| Reverso solo si RPI RECHAZADO o 404 > 30 min | glosario | `Transferencia` + `ReversarTransferenciaUseCase` |
| ACEPTADO nunca se reversa | glosario | tabla de transiciones: estados finales sin salida |
| Mismo Idempotency-Key = misma respuesta | §6 | tabla `idempotencia` |

Resultado de las 12 solicitudes de ejemplo (verificado en `TransferenciaApiIT`): 1 ACEPTADA (GMF 800 sobre los 200.000 que exceden el tope), 2 RECHAZADA `SALDO_INSUFICIENTE` (1.000.000 + GMF 4.000 > saldo), 3 réplica idéntica de la 2, 4 RECHAZADA `CUENTA_BLOQUEADA`, 5 ACEPTADA (exenta, saldo queda 0,01), 6 403 (no titular), 7 y 8 ACEPTADAS (el 8 llega justo al tope de 50 M), 9 ACEPTADA saldo 0,00, 10 ACEPTADA con GMF 4 (el acumulado ya está en el tope), 11 ACEPTADA con GMF 1 (0,5 sube), 12 400 (monto negativo).

## 2. Requisitos

**Funcionales:** crear transferencia, consultarla, consultar movimientos (más reciente primero), reversar, verificar pendientes.

**No funcionales:** POST p99 < 3 s (el canal corta a los 3 s y reintenta 2 veces con la misma llave); extracto p95 < 300 ms incluso con 1,1 M de movimientos/mes; 95 TPS pico; cero débitos duplicados/perdidos; multi-instancia; datos sensibles enmascarados/cifrados; secretos por entorno.

## 3. Riesgos y escenarios de falla (resumen; detalle en `RIESGOS.md`)

1. Doble clic / reintento del canal (3 s) → llave idempotente transaccional.
2. Dos débitos simultáneos sobre la misma cuenta → fila de cuenta bloqueada (`FOR UPDATE`).
3. RPI lenta (p99 9 s, 0,4 % > 10 s) → llamada **sin conexión de BD retenida**, timeout 12 s, resultado desconocido ⇒ `EN_VERIFICACION`, jamás rechazo.
4. RPI 503 / caída → retry acotado + circuit breaker → `EN_VERIFICACION`.
5. Caída de instancia entre débito y envío → el barrido recupera `RECIBIDA` vencidas; la consulta por referencia decide.
6. Consulta pesada que agota el pool (incidente 30-oct) → keyset + pool de lectura separado con `statement_timeout`.
7. Fuga de PII en logs → `toString` enmascarado en comandos/VO, nunca se loguea el documento ni la cuenta destino.

## 4. Arquitectura

Hexagonal con tres capas y dependencia hacia adentro (`infrastructure → application → domain`):

```
com.baf.transferencias
├─ domain
│  ├─ model        Cuenta, Transferencia, Movimiento (+ enums de estado/tipo/motivo)
│  ├─ valueobject  DocumentoCliente, Enmascarado
│  ├─ exception    errores de negocio y de acceso
│  └─ repository   puertos de persistencia (interfaces)
├─ application
│  ├─ usecase      Crear, Consultar, ConsultarMovimientos, VerificarPendiente, Reversar
│  └─ port         RpiPort, CifradorPort, UnidadDeTrabajo
└─ infrastructure
   ├─ entrypoint.rest   controllers + DTOs + manejo de errores
   ├─ persistence       repositorios R2DBC (SQL explícito)
   ├─ security          JWT HS256, AES-GCM
   ├─ rpi               cliente WebClient + Resilience4j
   ├─ scheduler         barrido de pendientes
   └─ config            pools, transacciones, propiedades
```

Componentes **no** creados y por qué (YAGNI): `domain.service` (la regla GMF vive en `Cuenta`, que es quien tiene los datos), `Dinero` (BigDecimal con escala fija en un solo sitio; un VO añadiría conversión en cada capa sin proteger nada que no proteja ya `Cuenta`), `CuentaId`/`TransferenciaId`/`ReferenciaRpi`/`IdempotencyKey` (envolverían `String`/`UUID` sin invariantes propias), mapeadores, factories, builders, CQRS, eventos.

## 5. Flujo de `POST /v1/transferencias`

```mermaid
sequenceDiagram
  participant C as Canal
  participant S as Servicio
  participant DB as PostgreSQL
  participant R as RPI
  C->>S: POST + Idempotency-Key (JWT)
  S->>S: validar comando (fail fast)
  S->>DB: leer cuenta; sub == titular? (si no: 403)
  rect rgb(235,245,255)
  Note over S,DB: UNA transacción corta (sin llamadas externas)
  S->>DB: INSERT idempotencia ON CONFLICT DO NOTHING
  alt llave ya existía
    S->>DB: devolver transferencia existente (o 422 si cambió el cuerpo)
  else nueva
    S->>DB: SELECT cuenta FOR UPDATE
    S->>S: reglas (estado, tope, saldo+GMF)
    S->>DB: UPDATE cuenta, INSERT transferencia, INSERT movimientos
  end
  end
  S-->>R: (desacoplado) POST /rpi/v2/pagos  timeout 12 s, retry solo 503
  S-->>C: espera ≤ 2,5 s; si RPI no respondió: 202 RECIBIDA
  R-->>S: ACEPTADO → ACEPTADA | RECHAZADO → RECHAZADA + REVERSO | 503/timeout → EN_VERIFICACION
  Note over S,R: Barrido: GET por referencia → ACEPTADO / RECHAZADO+reverso / 404 <30 min espera / 404 ≥30 min REVERSADA
```

Por qué responder a los 2,5 s sin cancelar la llamada a la RPI: el canal corta a 3 s; si la petición HTTP se cancelara con el canal, el débito quedaría confirmado sin resultado. La llamada continúa desacoplada (`cache()` + suscripción propia) y el canal ve `RECIBIDA` y sondea `GET /v1/transferencias/{id}` o reintenta con la misma llave y recibe el estado actual.

## 6. Máquina de estados de `Transferencia`

```
RECIBIDA ──► ACEPTADA
   │  ├────► RECHAZADA   (regla de negocio, o RPI RECHAZADO + reverso)
   │  ├────► EN_VERIFICACION ──► ACEPTADA
   │  │                    ├────► RECHAZADA (+ reverso)
   │  │                    └────► REVERSADA (404 ≥ 30 min)
   └──────► REVERSADA   (solo si el proceso murió antes de pasar a EN_VERIFICACION)
```
ACEPTADA, RECHAZADA y REVERSADA son finales. Cualquier otra transición lanza `TransicionInvalidaException`.

## 7. Concurrencia (double spending)

| Alternativa | Veredicto |
|---|---|
| **Pesimista: `SELECT … FOR UPDATE` de la fila de cuenta dentro de una transacción corta** | **Elegida.** La regla necesita leer saldo, acumulado diario y acumulado mensual (el GMF depende de él) y decidir; serializar por cuenta lo hace correcto por construcción. Cuentas distintas no se bloquean entre sí. |
| Optimista (columna `version`) | Descartada: bajo contención sobre una misma cuenta (nómina) genera reintentos y fallos en cascada; más código para el mismo resultado. |
| `UPDATE … SET saldo = saldo − x WHERE saldo >= x` | Descartada como mecanismo único: protege el saldo pero no el GMF exento ni el tope diario sin lógica extra en SQL; reparte reglas entre dominio y SQL. Se conserva `CHECK (saldo_disponible >= 0)` como cinturón. |

Seguridad adicional: la transacción nunca contiene llamadas a la RPI (conexión retenida ≤ unos ms) y `lock_timeout` evita esperas indefinidas. Orden de bloqueo fijo: `transferencia → cuenta`; el flujo de creación solo bloquea la cuenta (la transferencia es nueva), así que no hay ciclos.

Prueba: `ConcurrenciaIT` lanza 20 débitos simultáneos de 100.000 (+GMF 400) sobre una cuenta con 1.000.000 → exactamente 9 aceptados, saldo final exacto, nunca negativo.

## 8. Idempotencia

`idempotencia(cuenta_origen, idempotency_key)` es la **clave primaria**; la unicidad la garantiza la base, por lo que funciona con múltiples instancias.

1. `INSERT … ON CONFLICT DO NOTHING` en la misma transacción que el débito. Si otra petición con la misma llave está en vuelo, el índice único **espera** su commit (no hay ventana de carrera) y luego reporta conflicto.
2. Conflicto ⇒ se compara la huella (HMAC) del cuerpo; distinta ⇒ 422; igual ⇒ se devuelve la transferencia **en su estado actual** (no se guarda una copia congelada de la respuesta: el estado vigente es más verdadero para un canal que reintenta).
3. Si la transacción falla, la llave se revierte con ella: el reintento se ejecuta limpio.
4. Los rechazos de negocio también consumen la llave (la solicitud 3 repite la 2 y recibe la misma respuesta aunque el saldo hubiera cambiado).
5. Validaciones previas (400/403) no consumen la llave.

## 9. Resiliencia frente a la RPI

| Parámetro | Valor | Razón |
|---|---|---|
| Timeout del pago | **12 s** | p99 = 9 s; 0,4 % supera 10 s. Un timeout de 3 s clasificaría como "desconocido" ~4–5 % de pagos que sí llegarían (y de ellos el 71 % ACEPTADO). Como la llamada es no bloqueante y no retiene conexión de BD, esperar más cuesta solo memoria. 12 s cubre la cola práctica; lo que exceda va a `EN_VERIFICACION`, nunca a rechazo. No se elige 30 s: la cola es sin cota y alargaría recursos sin ganancia (el barrido resuelve). |
| Timeout de consulta | 5 s | GET es lectura de un registro; si falla, se reintenta en el siguiente barrido. |
| Retry | 1 reintento solo ante 503 `RPI-NR` (espera 300 ms) | El contrato dice que 503 "puede reenviarse". **Timeout no se reintenta**: no sabemos si llegó; se consulta por referencia. La referencia es la misma ⇒ un 409 se interpreta como el resultado original. |
| 409 `RPI-DUP` | Se usa `resultado_original` | Es el pago ya procesado, no un error. |
| Circuit breaker | ventana 20 llamadas, ≥10 mínimas, abre al 50 % de fallos (503/timeout), 15 s abierto | La tasa base de fallos es 0,4 %: no abre en operación normal; si la RPI cae, deja de consumir recursos y las transferencias van a `EN_VERIFICACION`. |
| 401 | Se registra como ERROR y es "desconocido" | Un problema nuestro de credenciales nunca debe rechazar (y reversar) pagos. |

## 10. Persistencia

Tablas: `cuentas`, `transferencias`, `movimientos`, `idempotencia` (ninguna más).

- `cuentas` PK `id`; `CHECK saldo >= 0`; el acumulado diario/mensual lleva su periodo (`dia_acumulado`, `mes_acumulado`) y se reinicia de forma perezosa al operar en un periodo nuevo (sin job de cierre).
- `transferencias` PK `id UUID`; `UNIQUE(referencia_rpi)`; índice parcial `(verificar_despues_de) WHERE estado IN ('RECIBIDA','EN_VERIFICACION')` (solo los pendientes, no los 620.000/día).
- `movimientos` PK `id` identity (monótono por cuenta porque se inserta con la cuenta bloqueada); **índice `(cuenta_id, fecha_contable DESC, id DESC)`** que sirve el extracto sin ordenar.
- `idempotencia` PK `(cuenta_origen, idempotency_key)`; FK diferida a `transferencias`.

## 11. Extracto: paginación

| Alternativa | Veredicto |
|---|---|
| OFFSET | Descartada: el coste crece con la página (log: 380 ms en página 120 → 5,9 s en 1790) y obliga a ordenar/recorrer todo lo anterior. Causa raíz del incidente. |
| **Keyset (seek)** | **Elegida.** `WHERE (fecha_contable, id) < (:f, :id) ORDER BY fecha_contable DESC, id DESC LIMIT 51`. Coste constante: baja por el índice directo a la posición y lee 51 filas, sin ordenar, en la página 1 o en la 22.000. |
| Cursor de BD (`DECLARE CURSOR`) | Descartada: retiene conexión y transacción entre peticiones, justo el recurso que se agotó. |

El cursor se expone opaco (base64 de `fecha:id`). Medición real sobre 1,2 M de filas en `INCIDENTE.md`.

## 12. Estrategia de pruebas

| Tipo | Clase | Qué prueba |
|---|---|---|
| Unitaria | `CuentaTest`, `TransferenciaTest`, `EnmascaradoTest` | GMF/tope/saldo, transiciones, enmascarado |
| Integración | `PersistenciaIT`, `TransferenciaApiIT` | SQL real (Testcontainers), keyset, JWT, idempotencia, las 12 solicitudes del enunciado, escenarios RPI con WireMock (incl. respuesta de 11 s) |
| Contrato | `RpiContractTest` | Pact del consumidor: POST 200/409/503, GET 200/404 |
| Concurrencia | `ConcurrenciaIT` | 20 débitos simultáneos; misma llave ×10 |
| Rendimiento | `MovimientosPerformanceTest` (`gradlew performanceTest`) | p95 < 300 ms sobre 1,2 M de movimientos de una cuenta |
