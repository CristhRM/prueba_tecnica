package com.baf.transferencias.infrastructure.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** Secretos: siempre desde variables de entorno (JWT_SECRET, DATA_KEY); sin valores por defecto. */
@ConfigurationProperties("baf.seguridad")
public record SeguridadProperties(String jwtSecret, String dataKey) {
}
