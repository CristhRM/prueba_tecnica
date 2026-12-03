package com.baf.transferencias.support;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.autoconfigure.web.reactive.AutoConfigureWebTestClient;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.core.io.ClassPathResource;
import org.springframework.r2dbc.connection.init.ResourceDatabasePopulator;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.testcontainers.containers.PostgreSQLContainer;

import java.time.Instant;
import java.time.ZoneId;
import java.util.Base64;
import java.util.Date;
import java.util.Map;

import io.r2dbc.spi.ConnectionFactory;

/**
 * Base de las pruebas de integración: PostgreSQL real (Testcontainers), RPI simulada con WireMock y reloj fijo
 * en 2 de noviembre de 2026, 10:00 Bogotá. Contenedor y WireMock se comparten entre clases (arranque único).
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureWebTestClient(timeout = "60000")
@Import(IntegracionBase.RelojDePrueba.class)
public abstract class IntegracionBase {

    public static final String JWT_SECRET = "secreto-de-pruebas-con-mas-de-32-caracteres!!";
    public static final Instant INICIO = Instant.parse("2026-11-02T15:00:00Z");

    protected static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");
    protected static final WireMockServer RPI = new WireMockServer(WireMockConfiguration.options().dynamicPort());

    static {
        POSTGRES.start();
        RPI.start();
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class RelojDePrueba {
        @Bean
        @Primary
        RelojMutable relojMutable() {
            return new RelojMutable(INICIO, ZoneId.of("America/Bogota"));
        }
    }

    @DynamicPropertySource
    static void propiedades(DynamicPropertyRegistry r) {
        r.add("baf.db.host", POSTGRES::getHost);
        r.add("baf.db.port", () -> POSTGRES.getMappedPort(5432));
        r.add("baf.db.name", POSTGRES::getDatabaseName);
        r.add("baf.db.user", POSTGRES::getUsername);
        r.add("baf.db.password", POSTGRES::getPassword);
        r.add("baf.seguridad.jwt-secret", () -> JWT_SECRET);
        r.add("baf.seguridad.data-key", () -> Base64.getEncoder().encodeToString(new byte[32]));
        r.add("baf.rpi.base-url", RPI::baseUrl);
        r.add("baf.rpi.usuario", () -> "baf");
        r.add("baf.rpi.clave", () -> "clave");
        r.add("baf.transferencias.barrido-habilitado", () -> "false");
    }

    @Autowired
    protected WebTestClient web;
    @Autowired
    protected RelojMutable reloj;
    @Autowired
    @Qualifier("escrituraClient")
    protected DatabaseClient db;
    @Autowired
    @Qualifier("escrituraPool")
    private ConnectionFactory conexiones;

    @BeforeEach
    void reiniciarEstado() {
        db.sql("TRUNCATE movimientos, idempotencia, transferencias, cuentas CASCADE").then().block();
        new ResourceDatabasePopulator(new ClassPathResource("data.sql")).populate(conexiones).block();
        RPI.resetAll();
        reloj.fijar(INICIO);
    }

    protected static String token(String sub) {
        try {
            SignedJWT jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.HS256), new JWTClaimsSet.Builder()
                    .subject(sub)
                    .expirationTime(new Date(System.currentTimeMillis() + 3_600_000))
                    .build());
            jwt.sign(new MACSigner(JWT_SECRET.getBytes()));
            return jwt.serialize();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    protected WebTestClient.ResponseSpec transferir(String sub, String llave, String cuentaOrigen,
                                                    String bancoDestino, String cuentaDestino,
                                                    String documentoDestino, String monto) {
        return web.post().uri("/v1/transferencias")
                .header("Authorization", "Bearer " + token(sub))
                .header("Idempotency-Key", llave)
                .bodyValue(Map.of("cuenta_origen", cuentaOrigen, "banco_destino", bancoDestino,
                        "cuenta_destino", cuentaDestino, "documento_destino", documentoDestino,
                        "monto", new java.math.BigDecimal(monto), "concepto", "prueba"))
                .exchange();
    }

    protected java.math.BigDecimal saldo(String cuentaId) {
        return db.sql("SELECT saldo_disponible FROM cuentas WHERE id = :id").bind("id", cuentaId)
                .map((row, meta) -> row.get("saldo_disponible", java.math.BigDecimal.class)).one().block();
    }

    protected long contar(String sql) {
        return db.sql(sql).map((row, meta) -> row.get(0, Long.class)).one().block();
    }
}
