package com.baf.transferencias.domain.exception;

public class RecursoNoEncontradoException extends RuntimeException {

    public RecursoNoEncontradoException(String recurso) {
        super(recurso + " no encontrada");
    }
}
