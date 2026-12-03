package com.baf.transferencias.infrastructure.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;

/**
 * Conexión a PostgreSQL con dos pools aislados: las escrituras (transferencias) nunca compiten por conexiones
 * con las lecturas pesadas (extractos). Esa separación es la mitigación estructural del incidente del 30-oct.
 */
@ConfigurationProperties("baf.db")
public record DbProperties(
        String host,
        String hostLectura,
        @DefaultValue("5432") int port,
        String name,
        String user,
        String password,
        @DefaultValue Pool escritura,
        @DefaultValue Pool lectura) {

    public record Pool(
            @DefaultValue("20") int max,
            @DefaultValue("2s") Duration acquireTimeout,
            @DefaultValue("10s") Duration statementTimeout,
            @DefaultValue("5s") Duration lockTimeout) {
    }
}
