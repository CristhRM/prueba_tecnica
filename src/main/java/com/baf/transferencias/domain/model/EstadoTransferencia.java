package com.baf.transferencias.domain.model;

public enum EstadoTransferencia {
    RECIBIDA,
    EN_VERIFICACION,
    ACEPTADA,
    RECHAZADA,
    REVERSADA;

    /** Tabla única de transiciones válidas; los estados finales no tienen salida. */
    public boolean permite(EstadoTransferencia destino) {
        return switch (this) {
            case RECIBIDA -> destino == EN_VERIFICACION || destino == ACEPTADA
                    || destino == RECHAZADA || destino == REVERSADA;
            case EN_VERIFICACION -> destino == ACEPTADA || destino == RECHAZADA || destino == REVERSADA;
            case ACEPTADA, RECHAZADA, REVERSADA -> false;
        };
    }

    public boolean esPendiente() {
        return this == RECIBIDA || this == EN_VERIFICACION;
    }
}
