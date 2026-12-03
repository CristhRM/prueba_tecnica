package com.baf.transferencias.rpi;

import au.com.dius.pact.consumer.MockServer;
import au.com.dius.pact.consumer.dsl.PactDslJsonBody;
import au.com.dius.pact.consumer.dsl.PactDslWithProvider;
import au.com.dius.pact.consumer.junit5.PactConsumerTestExt;
import au.com.dius.pact.consumer.junit5.PactTestFor;
import au.com.dius.pact.core.model.PactSpecVersion;
import au.com.dius.pact.core.model.RequestResponsePact;
import au.com.dius.pact.core.model.annotations.Pact;
import com.baf.transferencias.application.port.ResultadoRpi;
import com.baf.transferencias.application.port.ResultadoRpi.Estado;
import com.baf.transferencias.application.port.SolicitudPagoRpi;
import com.baf.transferencias.infrastructure.config.RpiProperties;
import com.baf.transferencias.infrastructure.rpi.RpiHttpClient;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.web.reactive.function.client.WebClient;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Contrato consumidor del servicio con la RPI (4.2 del enunciado). Genera build/pacts/transferencias-rpi.json,
 * que el equipo de la RPI puede verificar contra su implementación real.
 */
@ExtendWith(PactConsumerTestExt.class)
@PactTestFor(providerName = "rpi", pactVersion = PactSpecVersion.V3)
class RpiContractTest {

    private static final String REF = "BAF0123456789abcdef0123456789abcd";
    private static final Map<String, String> JSON = Map.of("Content-Type", "application/json; charset=UTF-8");
    private static final Map<String, String> PETICION = Map.of("Content-Type", "application/json");

    private static PactDslJsonBody pagoRequest() {
        return new PactDslJsonBody()
                .stringType("referencia", REF)
                .stringType("banco_origen", "0099")
                .stringType("banco_destino", "0051")
                .stringType("cuenta_destino", "4455667788")
                .stringType("documento_destino", "CC 80221453")
                .decimalType("monto", 500000.00)
                .stringType("fecha_hora", "2026-11-02T10:00:00-05:00");
    }

    private static PactDslJsonBody resultado(String estado, String codigo) {
        return new PactDslJsonBody().stringValue("estado", estado).stringValue("codigo", codigo)
                .stringType("id_rpi", "RPI-123");
    }

    private static RpiHttpClient cliente(MockServer servidor) {
        RpiProperties props = new RpiProperties(servidor.getUrl(), "baf", "clave", Duration.ofSeconds(1),
                Duration.ofSeconds(5), Duration.ofSeconds(5), 1, Duration.ofMillis(10), 20, 10, 50f,
                Duration.ofSeconds(15));
        return new RpiHttpClient(WebClient.builder(), props);
    }

    private static SolicitudPagoRpi pago() {
        return new SolicitudPagoRpi(REF, "0051", "4455667788", "CC 80221453", new BigDecimal("500000.00"),
                Instant.parse("2026-11-02T15:00:00Z"));
    }

    // ---- POST /rpi/v2/pagos ----

    @Pact(consumer = "transferencias-service")
    RequestResponsePact pagoAceptado(PactDslWithProvider b) {
        return b.uponReceiving("pago aceptado").path("/rpi/v2/pagos").method("POST").headers(PETICION).body(pagoRequest())
                .willRespondWith().status(200).headers(JSON).body(resultado("ACEPTADO", "OK")).toPact();
    }

    @Test
    @PactTestFor(pactMethod = "pagoAceptado")
    void pagoAceptado(MockServer servidor) {
        ResultadoRpi r = cliente(servidor).enviarPago(pago()).block();
        assertThat(r.estado()).isEqualTo(Estado.ACEPTADO);
        assertThat(r.idRpi()).isEqualTo("RPI-123");
    }

    @Pact(consumer = "transferencias-service")
    RequestResponsePact pagoRechazado(PactDslWithProvider b) {
        return b.uponReceiving("pago rechazado").path("/rpi/v2/pagos").method("POST").headers(PETICION).body(pagoRequest())
                .willRespondWith().status(200).headers(JSON).body(resultado("RECHAZADO", "RPI-CUENTA-INVALIDA"))
                .toPact();
    }

    @Test
    @PactTestFor(pactMethod = "pagoRechazado")
    void pagoRechazado(MockServer servidor) {
        ResultadoRpi r = cliente(servidor).enviarPago(pago()).block();
        assertThat(r.estado()).isEqualTo(Estado.RECHAZADO);
        assertThat(r.codigo()).isEqualTo("RPI-CUENTA-INVALIDA");
    }

    @Pact(consumer = "transferencias-service")
    RequestResponsePact pagoDuplicado(PactDslWithProvider b) {
        var cuerpo = new PactDslJsonBody().stringValue("codigo", "RPI-DUP")
                .object("resultado_original").stringValue("estado", "ACEPTADO").stringValue("codigo", "OK")
                .stringType("id_rpi", "RPI-123").closeObject();
        return b.given("la referencia ya fue enviada en las últimas 24 h")
                .uponReceiving("pago con referencia repetida").path("/rpi/v2/pagos").method("POST")
                                .headers(PETICION).body(pagoRequest()).willRespondWith().status(409).headers(JSON).body(cuerpo).toPact();
    }

    @Test
    @PactTestFor(pactMethod = "pagoDuplicado")
    void pagoDuplicadoAdoptaElResultadoOriginal(MockServer servidor) {
        ResultadoRpi r = cliente(servidor).enviarPago(pago()).block();
        assertThat(r.estado()).isEqualTo(Estado.ACEPTADO);
    }

    @Pact(consumer = "transferencias-service")
    RequestResponsePact pagoNoRecibido(PactDslWithProvider b) {
        return b.uponReceiving("la RPI no recibió el pago").path("/rpi/v2/pagos").method("POST").headers(PETICION)
                .body(pagoRequest()).willRespondWith().status(503).headers(JSON)
                .body(new PactDslJsonBody().stringValue("codigo", "RPI-NR")).toPact();
    }

    @Test
    @PactTestFor(pactMethod = "pagoNoRecibido")
    void pago503QuedaDesconocidoNuncaRechazado(MockServer servidor) {
        ResultadoRpi r = cliente(servidor).enviarPago(pago()).block();
        assertThat(r.estado()).isEqualTo(Estado.DESCONOCIDO);
    }

    // ---- GET /rpi/v2/pagos/{referencia} ----

    @Pact(consumer = "transferencias-service")
    RequestResponsePact consultaAceptado(PactDslWithProvider b) {
        return b.given("existe un pago aceptado con esa referencia")
                .uponReceiving("consulta de pago aceptado").path("/rpi/v2/pagos/" + REF).method("GET")
                .willRespondWith().status(200).headers(JSON).body(resultado("ACEPTADO", "OK")).toPact();
    }

    @Test
    @PactTestFor(pactMethod = "consultaAceptado")
    void consultaAceptado(MockServer servidor) {
        assertThat(cliente(servidor).consultar(REF).block().estado()).isEqualTo(Estado.ACEPTADO);
    }

    @Pact(consumer = "transferencias-service")
    RequestResponsePact consultaEnProceso(PactDslWithProvider b) {
        return b.given("existe un pago en proceso con esa referencia")
                .uponReceiving("consulta de pago en proceso").path("/rpi/v2/pagos/" + REF).method("GET")
                .willRespondWith().status(200).headers(JSON).body(resultado("EN_PROCESO", "PEND")).toPact();
    }

    @Test
    @PactTestFor(pactMethod = "consultaEnProceso")
    void consultaEnProceso(MockServer servidor) {
        assertThat(cliente(servidor).consultar(REF).block().estado()).isEqualTo(Estado.EN_PROCESO);
    }

    @Pact(consumer = "transferencias-service")
    RequestResponsePact consultaNoExiste(PactDslWithProvider b) {
        return b.given("no existe un pago con esa referencia")
                .uponReceiving("consulta de pago inexistente").path("/rpi/v2/pagos/" + REF).method("GET")
                .willRespondWith().status(404).toPact();
    }

    @Test
    @PactTestFor(pactMethod = "consultaNoExiste")
    void consulta404EsNoEncontrado(MockServer servidor) {
        assertThat(cliente(servidor).consultar(REF).block().estado()).isEqualTo(Estado.NO_ENCONTRADO);
    }
}
