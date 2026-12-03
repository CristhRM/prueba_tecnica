package com.baf.transferencias.infrastructure.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;

/**
 * Tiempos de la RPI (p50 0,6 s, p95 2,4 s, p99 9 s, 0,4 % > 10 s). El timeout del pago es 12 s: cubre la cola
 * observada sin retener conexiones de BD (la llamada es no bloqueante) y, si aun así vence, el resultado queda
 * "desconocido" (EN_VERIFICACION), nunca rechazado.
 */
@ConfigurationProperties("baf.rpi")
public record RpiProperties(
        String baseUrl,
        String usuario,
        String clave,
        @DefaultValue("1s") Duration connectTimeout,
        @DefaultValue("12s") Duration timeoutPago,
        @DefaultValue("5s") Duration timeoutConsulta,
        @DefaultValue("2") int maxIntentos,
        @DefaultValue("300ms") Duration esperaReintento,
        @DefaultValue("20") int ventanaCircuito,
        @DefaultValue("10") int minimoLlamadasCircuito,
        @DefaultValue("50") float umbralFallosCircuito,
        @DefaultValue("15s") Duration esperaCircuitoAbierto) {
}
