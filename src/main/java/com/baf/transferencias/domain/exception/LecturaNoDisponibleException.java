package com.baf.transferencias.domain.exception;

/** La lectura no pudo atenderse a tiempo (pool de lectura saturado o statement_timeout): 503 con Retry-After. */
public class LecturaNoDisponibleException extends RuntimeException {

    public LecturaNoDisponibleException(Throwable causa) {
        super("Consulta no disponible temporalmente", causa);
    }
}
