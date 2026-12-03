package com.baf.transferencias.domain.exception;

/** Solicitud mal formada (400). Se lanza antes de tocar la base de datos. */
public class SolicitudInvalidaException extends RuntimeException {

    public SolicitudInvalidaException(String mensaje) {
        super(mensaje);
    }
}
