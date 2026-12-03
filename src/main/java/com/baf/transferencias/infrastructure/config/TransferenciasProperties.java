package com.baf.transferencias.infrastructure.config;

import com.baf.transferencias.application.usecase.ParametrosTransferencia;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;

@ConfigurationProperties("baf.transferencias")
public record TransferenciasProperties(
        @DefaultValue("2500ms") Duration esperaRespuestaCanal,
        @DefaultValue("60s") Duration arrendamientoRecibida,
        @DefaultValue("15s") Duration primeraVerificacion,
        @DefaultValue("60s") Duration arrendamientoVerificacion,
        @DefaultValue("30m") Duration ventanaSinRegistro,
        @DefaultValue("50") int loteVerificacion,
        @DefaultValue("10s") Duration intervaloBarrido,
        @DefaultValue("true") boolean barridoHabilitado) {

    public ParametrosTransferencia parametros() {
        return new ParametrosTransferencia(esperaRespuestaCanal, arrendamientoRecibida, primeraVerificacion,
                arrendamientoVerificacion, ventanaSinRegistro, loteVerificacion);
    }
}
