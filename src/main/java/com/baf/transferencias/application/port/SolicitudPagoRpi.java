package com.baf.transferencias.application.port;

import com.baf.transferencias.domain.valueobject.Enmascarado;

import java.math.BigDecimal;
import java.time.Instant;

/** Pago a enviar a la RPI. Lleva datos completos, por eso su toString los enmascara. */
public record SolicitudPagoRpi(String referencia, String bancoDestino, String cuentaDestino,
                               String documentoDestino, BigDecimal monto, Instant fechaHora) {

    @Override
    public String toString() {
        return "SolicitudPagoRpi[referencia=" + referencia + ", cuentaDestino="
                + Enmascarado.ultimos4(cuentaDestino) + ", monto=" + monto + "]";
    }
}
