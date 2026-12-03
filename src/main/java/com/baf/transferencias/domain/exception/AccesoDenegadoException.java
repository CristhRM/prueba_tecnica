package com.baf.transferencias.domain.exception;

/** El cliente no es titular de la cuenta (403). También cubre cuentas inexistentes para no permitir enumerarlas. */
public class AccesoDenegadoException extends RuntimeException {

    public AccesoDenegadoException() {
        super("No es titular de la cuenta indicada");
    }
}
