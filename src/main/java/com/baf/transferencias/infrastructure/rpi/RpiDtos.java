package com.baf.transferencias.infrastructure.rpi;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.math.BigDecimal;

/** Mensajes de la RPI con nombres explícitos: no dependen de la estrategia de nombres de Jackson del servicio. */
final class RpiDtos {

    private RpiDtos() {
    }

    record PagoRequest(
            @JsonProperty("referencia") String referencia,
            @JsonProperty("banco_origen") String bancoOrigen,
            @JsonProperty("banco_destino") String bancoDestino,
            @JsonProperty("cuenta_destino") String cuentaDestino,
            @JsonProperty("documento_destino") String documentoDestino,
            @JsonProperty("monto") BigDecimal monto,
            @JsonProperty("fecha_hora") String fechaHora) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record PagoResponse(
            @JsonProperty("estado") String estado,
            @JsonProperty("codigo") String codigo,
            @JsonProperty("id_rpi") String idRpi) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Conflicto(
            @JsonProperty("codigo") String codigo,
            @JsonProperty("resultado_original") PagoResponse resultadoOriginal) {
    }
}
