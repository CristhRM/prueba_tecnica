package com.baf.transferencias.application.usecase;

import java.time.Duration;

/** Tiempos y tamaños que gobiernan el ciclo de vida de una transferencia (valores en application.yml). */
public record ParametrosTransferencia(
        Duration esperaRespuestaCanal,
        Duration arrendamientoRecibida,
        Duration primeraVerificacion,
        Duration arrendamientoVerificacion,
        Duration ventanaSinRegistro,
        int loteVerificacion) {
}
