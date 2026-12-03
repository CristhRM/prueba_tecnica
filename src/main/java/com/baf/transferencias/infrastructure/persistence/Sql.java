package com.baf.transferencias.infrastructure.persistence;

import io.r2dbc.spi.Row;
import org.springframework.r2dbc.core.DatabaseClient;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** Utilidades mínimas para no repetir el manejo de nulos al enlazar parámetros. */
final class Sql {

    private Sql() {
    }

    static DatabaseClient.GenericExecuteSpec bind(DatabaseClient.GenericExecuteSpec spec, String nombre,
                                                  Object valor, Class<?> tipo) {
        return valor == null ? spec.bindNull(nombre, tipo) : spec.bind(nombre, valor);
    }

    static BigDecimal decimal(Row row, String col) {
        return row.get(col, BigDecimal.class);
    }

    static String texto(Row row, String col) {
        return row.get(col, String.class);
    }

    static UUID uuid(Row row, String col) {
        return row.get(col, UUID.class);
    }

    static Instant instante(Row row, String col) {
        return row.get(col, Instant.class);
    }
}
