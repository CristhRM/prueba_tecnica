package com.baf.transferencias.infrastructure.entrypoint.rest;

import com.baf.transferencias.application.usecase.ConsultarMovimientosUseCase.Pagina;
import com.baf.transferencias.domain.model.Movimiento;
import com.baf.transferencias.domain.model.Transferencia;
import com.baf.transferencias.domain.repository.MovimientoRepository.Cursor;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Base64;
import java.util.List;
import java.util.UUID;

/** Contratos JSON del canal (nombres explícitos). Solo exponen datos enmascarados. */
final class Dtos {

    private Dtos() {
    }

    record CrearTransferenciaRequest(
            @JsonProperty("cuenta_origen") String cuentaOrigen,
            @JsonProperty("banco_destino") String bancoDestino,
            @JsonProperty("cuenta_destino") String cuentaDestino,
            @JsonProperty("documento_destino") String documentoDestino,
            @JsonProperty("monto") BigDecimal monto,
            @JsonProperty("concepto") String concepto) {

        @Override
        public String toString() {
            return "CrearTransferenciaRequest[cuentaOrigen=" + cuentaOrigen + ", monto=" + monto + "]";
        }
    }

    record TransferenciaResponse(
            @JsonProperty("id") UUID id,
            @JsonProperty("estado") String estado,
            @JsonProperty("monto") BigDecimal monto,
            @JsonProperty("gmf") BigDecimal gmf,
            @JsonProperty("cuenta_destino") String cuentaDestino,
            @JsonProperty("codigo_motivo") String codigoMotivo,
            @JsonProperty("creada_en") Instant creadaEn) {

        static TransferenciaResponse de(Transferencia t) {
            return new TransferenciaResponse(t.id(), t.estado().name(), t.monto(), t.gmf(),
                    t.cuentaDestinoMascara(), t.codigoMotivo(), t.creadaEn());
        }
    }

    record MovimientoResponse(
            @JsonProperty("id") long id,
            @JsonProperty("fecha_contable") LocalDate fechaContable,
            @JsonProperty("tipo") String tipo,
            @JsonProperty("valor") BigDecimal valor,
            @JsonProperty("saldo_posterior") BigDecimal saldoPosterior,
            @JsonProperty("referencia") String referencia) {

        static MovimientoResponse de(Movimiento m) {
            return new MovimientoResponse(m.id(), m.fechaContable(), m.tipo().name(), m.valor(),
                    m.saldoPosterior(), m.referencia());
        }
    }

    @JsonInclude(JsonInclude.Include.ALWAYS)
    record MovimientosResponse(
            @JsonProperty("movimientos") List<MovimientoResponse> movimientos,
            @JsonProperty("siguiente_cursor") String siguienteCursor) {

        static MovimientosResponse de(Pagina pagina) {
            return new MovimientosResponse(
                    pagina.movimientos().stream().map(MovimientoResponse::de).toList(),
                    pagina.siguiente() == null ? null : codificar(pagina.siguiente()));
        }
    }

    record ErrorResponse(
            @JsonProperty("codigo") String codigo,
            @JsonProperty("mensaje") String mensaje) {
    }

    static String codificar(Cursor cursor) {
        String texto = cursor.fechaContable() + ":" + cursor.id();
        return Base64.getUrlEncoder().withoutPadding().encodeToString(texto.getBytes(StandardCharsets.UTF_8));
    }

    /** Devuelve null si no hay cursor; lanza IllegalArgumentException si está mal formado. */
    static Cursor decodificar(String cursor) {
        if (cursor == null || cursor.isBlank()) {
            return null;
        }
        try {
            String[] partes = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8).split(":");
            return new Cursor(LocalDate.parse(partes[0]), Long.parseLong(partes[1]));
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("cursor inválido", e);
        }
    }
}
