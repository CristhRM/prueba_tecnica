-- Esquema idempotente (CREATE ... IF NOT EXISTS): se aplica al arrancar. En producción lo gestionaría una herramienta
-- de migraciones; ver DECISIONES.md.

CREATE TABLE IF NOT EXISTS cuentas (
    id                    VARCHAR(20)   PRIMARY KEY,
    titular_documento     VARCHAR(30)   NOT NULL,
    tipo                  VARCHAR(10)   NOT NULL CHECK (tipo IN ('AHORROS', 'CORRIENTE', 'RECAUDO')),
    estado                VARCHAR(10)   NOT NULL CHECK (estado IN ('ACTIVA', 'BLOQUEADA')),
    saldo_disponible      NUMERIC(18,2) NOT NULL CHECK (saldo_disponible >= 0),
    exenta_gmf            BOOLEAN       NOT NULL,
    acumulado_exento_mes  NUMERIC(18,2) NOT NULL DEFAULT 0,
    mes_acumulado         CHAR(7)       NOT NULL,
    tope_diario           NUMERIC(18,2) NOT NULL,
    acumulado_dia         NUMERIC(18,2) NOT NULL DEFAULT 0,
    dia_acumulado         DATE          NOT NULL
);

CREATE TABLE IF NOT EXISTS transferencias (
    id                         UUID          PRIMARY KEY,
    cuenta_origen              VARCHAR(20)   NOT NULL REFERENCES cuentas (id),
    banco_destino              CHAR(4)       NOT NULL,
    cuenta_destino_mascara     VARCHAR(20)   NOT NULL,
    cuenta_destino_cifrada     TEXT          NOT NULL,
    documento_destino_cifrado  TEXT          NOT NULL,
    monto                      NUMERIC(18,2) NOT NULL CHECK (monto > 0),
    gmf                        NUMERIC(18,2) NOT NULL DEFAULT 0 CHECK (gmf >= 0),
    concepto                   VARCHAR(80),
    estado                     VARCHAR(20)   NOT NULL
        CHECK (estado IN ('RECIBIDA', 'EN_VERIFICACION', 'ACEPTADA', 'RECHAZADA', 'REVERSADA')),
    codigo_motivo              VARCHAR(40),
    referencia_rpi             VARCHAR(35)   NOT NULL UNIQUE,
    id_rpi                     VARCHAR(40),
    fecha_contable             DATE          NOT NULL,
    creada_en                  TIMESTAMPTZ   NOT NULL,
    actualizada_en             TIMESTAMPTZ   NOT NULL DEFAULT now(),
    verificar_despues_de       TIMESTAMPTZ
);

-- Solo las pendientes: el barrido nunca recorre las ~620.000 transferencias diarias ya resueltas.
CREATE INDEX IF NOT EXISTS ix_transferencias_pendientes
    ON transferencias (verificar_despues_de)
    WHERE estado IN ('RECIBIDA', 'EN_VERIFICACION');

CREATE TABLE IF NOT EXISTS movimientos (
    id                BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    cuenta_id         VARCHAR(20)   NOT NULL REFERENCES cuentas (id),
    transferencia_id  UUID          NOT NULL REFERENCES transferencias (id),
    tipo              VARCHAR(25)   NOT NULL CHECK (tipo IN ('DEBITO_TRANSFERENCIA', 'GMF', 'REVERSO')),
    fecha_contable    DATE          NOT NULL,
    valor             NUMERIC(18,2) NOT NULL,
    saldo_posterior   NUMERIC(18,2) NOT NULL,
    referencia        VARCHAR(40)   NOT NULL,
    creado_en         TIMESTAMPTZ   NOT NULL
);

-- Sirve el extracto con keyset sin ordenar: recorre el índice en el orden pedido y se detiene en LIMIT.
CREATE INDEX IF NOT EXISTS ix_mov_cuenta_fecha_id
    ON movimientos (cuenta_id, fecha_contable DESC, id DESC);

CREATE TABLE IF NOT EXISTS idempotencia (
    cuenta_origen     VARCHAR(20) NOT NULL,
    idempotency_key   VARCHAR(64) NOT NULL,
    huella_solicitud  CHAR(64)    NOT NULL,
    transferencia_id  UUID        NOT NULL
        REFERENCES transferencias (id) DEFERRABLE INITIALLY DEFERRED,
    creada_en         TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (cuenta_origen, idempotency_key)
);
