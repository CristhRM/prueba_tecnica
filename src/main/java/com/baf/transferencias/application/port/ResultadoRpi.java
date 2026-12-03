package com.baf.transferencias.application.port;

/**
 * Lo que el servicio sabe de un pago ante la RPI. DESCONOCIDO cubre timeout, 503 agotado, circuito abierto
 * y cualquier error: nunca se interpreta como rechazo.
 */
public record ResultadoRpi(Estado estado, String codigo, String idRpi) {

    public enum Estado {
        ACEPTADO, RECHAZADO, EN_PROCESO, NO_ENCONTRADO, DESCONOCIDO
    }

    public static ResultadoRpi desconocido() {
        return new ResultadoRpi(Estado.DESCONOCIDO, null, null);
    }
}
