package com.baf.transferencias.application.usecase;

import com.baf.transferencias.domain.exception.SolicitudInvalidaException;
import com.baf.transferencias.domain.valueobject.DocumentoCliente;
import com.baf.transferencias.domain.valueobject.Enmascarado;

import java.math.BigDecimal;

/** Orden de transferencia ya autenticada. Valida su forma al construirse (fail fast, antes de tocar la BD). */
public record ComandoCrearTransferencia(
        DocumentoCliente solicitante,
        String idempotencyKey,
        String cuentaOrigen,
        String bancoDestino,
        String cuentaDestino,
        String documentoDestino,
        BigDecimal monto,
        String concepto) {

    public ComandoCrearTransferencia {
        requerido(idempotencyKey, "Idempotency-Key");
        if (idempotencyKey.length() > 64) {
            throw new SolicitudInvalidaException("Idempotency-Key supera 64 caracteres");
        }
        requerido(cuentaOrigen, "cuenta_origen");
        if (bancoDestino == null || !bancoDestino.matches("\\d{4}")) {
            throw new SolicitudInvalidaException("banco_destino debe tener 4 dígitos");
        }
        if (cuentaDestino == null || !cuentaDestino.matches("\\d{6,17}")) {
            throw new SolicitudInvalidaException("cuenta_destino debe tener entre 6 y 17 dígitos");
        }
        requerido(documentoDestino, "documento_destino");
        if (monto == null || monto.signum() <= 0) {
            throw new SolicitudInvalidaException("monto debe ser mayor que cero");
        }
        if (monto.stripTrailingZeros().scale() > 2) {
            throw new SolicitudInvalidaException("monto admite máximo 2 decimales");
        }
        if (concepto != null && concepto.length() > 80) {
            throw new SolicitudInvalidaException("concepto supera 80 caracteres");
        }
        monto = monto.setScale(2);
    }

    /** Texto canónico de lo que el cliente pidió; su HMAC detecta una llave reutilizada con otro cuerpo. */
    String firma() {
        return String.join("|", cuentaOrigen, bancoDestino, cuentaDestino, documentoDestino,
                monto.toPlainString(), concepto == null ? "" : concepto);
    }

    private static void requerido(String valor, String campo) {
        if (valor == null || valor.isBlank()) {
            throw new SolicitudInvalidaException(campo + " es obligatorio");
        }
    }

    @Override
    public String toString() {
        return "ComandoCrearTransferencia[cuentaOrigen=" + cuentaOrigen + ", cuentaDestino="
                + Enmascarado.ultimos4(cuentaDestino) + ", monto=" + monto + "]";
    }
}
