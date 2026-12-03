package com.baf.transferencias.domain.exception;

import com.baf.transferencias.domain.model.EstadoTransferencia;

public class TransicionInvalidaException extends RuntimeException {

    public TransicionInvalidaException(EstadoTransferencia origen, EstadoTransferencia destino) {
        super("Transición no permitida: " + origen + " -> " + destino);
    }
}
