package com.baf.transferencias.api;

import com.baf.transferencias.application.usecase.VerificarTransferenciaPendienteUseCase;
import com.baf.transferencias.support.IntegracionBase;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/** Las 12 solicitudes del enunciado y los flujos resilientes de la RPI, contra PostgreSQL y RPI simulada reales. */
class TransferenciaApiIT extends IntegracionBase {

    private static final String SUB_ANA = "CC 1094887321";

    @Autowired
    private VerificarTransferenciaPendienteUseCase verificar;

    private static void rpiAcepta() {
        RPI.stubFor(post(urlEqualTo("/rpi/v2/pagos")).willReturn(aResponse().withStatus(200)
                .withHeader("Content-Type", "application/json")
                .withBody("{\"estado\":\"ACEPTADO\",\"codigo\":\"OK\",\"id_rpi\":\"RPI-1\"}")));
    }

    private static void rpiRechaza() {
        RPI.stubFor(post(urlEqualTo("/rpi/v2/pagos")).willReturn(aResponse().withStatus(200)
                .withHeader("Content-Type", "application/json")
                .withBody("{\"estado\":\"RECHAZADO\",\"codigo\":\"RPI-CUENTA-INVALIDA\",\"id_rpi\":\"RPI-2\"}")));
    }

    private static void rpiNoRecibe() {
        RPI.stubFor(post(urlEqualTo("/rpi/v2/pagos")).willReturn(aResponse().withStatus(503)
                .withHeader("Content-Type", "application/json").withBody("{\"codigo\":\"RPI-NR\"}")));
    }

    private static void rpiConsulta(int status, String cuerpo) {
        RPI.stubFor(get(urlPathMatching("/rpi/v2/pagos/.*")).willReturn(aResponse().withStatus(status)
                .withHeader("Content-Type", "application/json").withBody(cuerpo)));
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> postOk(String sub, String llave, String origen, String banco, String cuenta,
                                       String doc, String monto) {
        return transferir(sub, llave, origen, banco, cuenta, doc, monto)
                .expectStatus().isAccepted().expectBody(Map.class).returnResult().getResponseBody();
    }

    private Map<?, ?> obtener(Object id) {
        return web.get().uri("/v1/transferencias/{id}", id).header("Authorization", "Bearer " + token(SUB_ANA))
                .exchange().expectStatus().isOk().expectBody(Map.class).returnResult().getResponseBody();
    }

    // ---- Las 12 solicitudes ----

    @Test
    void solicitud01_aceptadaConGmfSobreElExcesoDelTopeExento() {
        rpiAcepta();
        Map<String, Object> r = postOk(SUB_ANA, "k-7f3a", "1001-2233-01", "0051", "4455667788", "CC 80221453",
                "500000.00");
        assertThat(r.get("estado")).isEqualTo("ACEPTADA");
        assertThat(new BigDecimal(r.get("gmf").toString())).isEqualByComparingTo("800");
        assertThat(r.get("cuenta_destino")).isEqualTo("XXXX7788");
        assertThat(saldo("1001-2233-01")).isEqualByComparingTo("3999200.00");
        assertThat(contar("SELECT count(*) FROM movimientos WHERE cuenta_id = '1001-2233-01'")).isEqualTo(2);
    }

    @Test
    void solicitud02y03_saldoInsuficienteYReintentoIdempotente() {
        rpiAcepta();
        Map<String, Object> primera = postOk(SUB_ANA, "k-91bc", "1001-2233-02", "0013", "009988776611",
                "CC 1020304050", "1000000.00");
        Map<String, Object> repetida = postOk(SUB_ANA, "k-91bc", "1001-2233-02", "0013", "009988776611",
                "CC 1020304050", "1000000.00");

        assertThat(primera.get("estado")).isEqualTo("RECHAZADA");
        assertThat(primera.get("codigo_motivo")).isEqualTo("SALDO_INSUFICIENTE");
        assertThat(repetida.get("id")).isEqualTo(primera.get("id"));
        assertThat(contar("SELECT count(*) FROM transferencias")).isEqualTo(1);
        assertThat(saldo("1001-2233-02")).isEqualByComparingTo("1000000.00");
        RPI.verify(0, postRequestedFor(urlEqualTo("/rpi/v2/pagos")));
    }

    @Test
    void solicitud04_cuentaBloqueadaSeRechaza() {
        Map<String, Object> r = postOk("CC 41922310", "k-c001", "1001-4410-07", "0007", "5566778899",
                "CC 39887766", "200000.00");
        assertThat(r.get("estado")).isEqualTo("RECHAZADA");
        assertThat(r.get("codigo_motivo")).isEqualTo("CUENTA_BLOQUEADA");
    }

    @Test
    void solicitud05_montoQueDejaSaldoEnUnCentavoSinGmf() {
        rpiAcepta();
        Map<String, Object> r = postOk("CC 1053776902", "k-55aa", "1001-5521-11", "0007", "3344556677",
                "NIT 901222333-1", "799999.99");
        assertThat(r.get("estado")).isEqualTo("ACEPTADA");
        assertThat(new BigDecimal(r.get("gmf").toString())).isEqualByComparingTo("0");
        assertThat(saldo("1001-5521-11")).isEqualByComparingTo("0.01");
    }

    @Test
    void solicitud06_quienNoEsTitularRecibe403SinConsumirLaLlave() {
        transferir(SUB_ANA, "k-55ab", "1001-5521-11", "0051", "4455667788", "CC 80221453", "100000.00")
                .expectStatus().isForbidden();
        assertThat(contar("SELECT count(*) FROM idempotencia")).isZero();
        assertThat(saldo("1001-5521-11")).isEqualByComparingTo("800000.00");
    }

    @Test
    void solicitud07y08_dosTransferenciasQueLlegaranExactamenteAlTopeDiario() {
        rpiAcepta();
        Map<String, Object> a = postOk("CE 778812", "k-6630-a", "1001-6630-04", "0051", "1234567890",
                "CC 1122334455", "30000000.00");
        Map<String, Object> b = postOk("CE 778812", "k-6630-b", "1001-6630-04", "0051", "1234567890",
                "CC 1122334455", "20000000.00");
        assertThat(new BigDecimal(a.get("gmf").toString())).isEqualByComparingTo("120000");
        assertThat(new BigDecimal(b.get("gmf").toString())).isEqualByComparingTo("80000");
        assertThat(b.get("estado")).isEqualTo("ACEPTADA");
        assertThat(saldo("1001-6630-04")).isEqualByComparingTo("4800000.00");
    }

    @Test
    void solicitud09_debitaTodoElSaldoSinDejarloNegativo() {
        rpiAcepta();
        Map<String, Object> r = postOk("CC 1094001777", "k-8812", "1001-8812-15", "0023", "7788990011",
                "CC 1094001888", "15000.50");
        assertThat(r.get("estado")).isEqualTo("ACEPTADA");
        assertThat(saldo("1001-8812-15")).isEqualByComparingTo("0.00");
    }

    @Test
    void solicitud10_gmfRedondeadoAlPeso() {
        rpiAcepta();
        Map<String, Object> r = postOk("CC 52110998", "k-9034", "1001-9034-22", "0051", "6677889900",
                "CC 52110999", "1000.00");
        assertThat(new BigDecimal(r.get("gmf").toString())).isEqualByComparingTo("4");
        assertThat(saldo("1001-9034-22")).isEqualByComparingTo("9798996.00");
    }

    @Test
    void solicitud11_gmfDeUnPesoPorRedondeoHaciaArriba() {
        rpiAcepta();
        Map<String, Object> r = postOk("NIT 900488123-4", "k-7700-x", "1001-7700-90", "0013", "001122334455",
                "NIT 800111222-3", "125.00");
        assertThat(new BigDecimal(r.get("gmf").toString())).isEqualByComparingTo("1");
        assertThat(saldo("1001-7700-90")).isEqualByComparingTo("912345552.55");
    }

    @Test
    void solicitud12_montoNegativoEs400() {
        transferir(SUB_ANA, "k-neg", "1001-2233-01", "0051", "4455667788", "CC 80221453", "-5.00")
                .expectStatus().isBadRequest();
    }

    // ---- Seguridad y errores ----

    @Test
    void sinTokenEs401YConTokenFirmadoConOtraClaveEs401() {
        web.post().uri("/v1/transferencias").exchange().expectStatus().isUnauthorized();
        web.get().uri("/v1/transferencias/{id}", UUID.randomUUID())
                .header("Authorization", "Bearer eyJhbGciOiJIUzI1NiJ9.e30.firmaInvalida")
                .exchange().expectStatus().isUnauthorized();
    }

    @Test
    void mismaLlaveConOtroCuerpoEs422() {
        rpiAcepta();
        postOk(SUB_ANA, "k-dup", "1001-2233-01", "0051", "4455667788", "CC 80221453", "1000.00");
        transferir(SUB_ANA, "k-dup", "1001-2233-01", "0051", "4455667788", "CC 80221453", "2000.00")
                .expectStatus().isEqualTo(422);
    }

    @Test
    void consultarTransferenciaAjenaEs404() {
        rpiAcepta();
        Map<String, Object> r = postOk(SUB_ANA, "k-aj", "1001-2233-01", "0051", "4455667788", "CC 80221453", "1000");
        web.get().uri("/v1/transferencias/{id}", r.get("id")).header("Authorization", "Bearer " + token("CC 41922310"))
                .exchange().expectStatus().isNotFound();
    }

    @Test
    void documentoYCuentaDestinoSeGuardanCifrados() {
        rpiAcepta();
        postOk(SUB_ANA, "k-cif", "1001-2233-01", "0051", "4455667788", "CC 80221453", "1000");
        String cuenta = db.sql("SELECT cuenta_destino_cifrada FROM transferencias")
                .map((row, meta) -> row.get(0, String.class)).one().block();
        String doc = db.sql("SELECT documento_destino_cifrado FROM transferencias")
                .map((row, meta) -> row.get(0, String.class)).one().block();
        assertThat(cuenta).doesNotContain("4455667788");
        assertThat(doc).doesNotContain("80221453");
    }

    // ---- Resiliencia frente a la RPI ----

    @Test
    void rpiRechazaReversaDebitoYGmf() {
        rpiRechaza();
        Map<String, Object> r = postOk(SUB_ANA, "k-rech", "1001-2233-01", "0051", "4455667788", "CC 80221453",
                "500000.00");
        assertThat(r.get("estado")).isEqualTo("RECHAZADA");
        assertThat(saldo("1001-2233-01")).isEqualByComparingTo("4500000.00");
        assertThat(contar("SELECT count(*) FROM movimientos WHERE tipo = 'REVERSO'")).isEqualTo(1);
    }

    @Test
    void rpi503SeReintentaUnaVezYQuedaEnVerificacionSinReversar() {
        rpiNoRecibe();
        Map<String, Object> r = postOk(SUB_ANA, "k-503", "1001-2233-01", "0051", "4455667788", "CC 80221453",
                "500000.00");
        assertThat(r.get("estado")).isEqualTo("EN_VERIFICACION");
        RPI.verify(2, postRequestedFor(urlEqualTo("/rpi/v2/pagos")));
        assertThat(saldo("1001-2233-01")).isEqualByComparingTo("3999200.00");
    }

    @Test
    void enVerificacionSeResuelveAceptadaAlConsultarPorReferencia() {
        rpiNoRecibe();
        Map<String, Object> r = postOk(SUB_ANA, "k-v1", "1001-2233-01", "0051", "4455667788", "CC 80221453",
                "500000.00");
        rpiConsulta(200, "{\"estado\":\"ACEPTADO\",\"codigo\":\"OK\",\"id_rpi\":\"RPI-9\"}");
        reloj.avanzar(Duration.ofSeconds(30));

        assertThat(verificar.ejecutar().block()).isEqualTo(1L);

        assertThat(obtener(r.get("id")).get("estado")).isEqualTo("ACEPTADA");
        assertThat(saldo("1001-2233-01")).isEqualByComparingTo("3999200.00");
    }

    @Test
    void enVerificacionSeResuelveRechazadaYReversa() {
        rpiNoRecibe();
        Map<String, Object> r = postOk(SUB_ANA, "k-v2", "1001-2233-01", "0051", "4455667788", "CC 80221453",
                "500000.00");
        rpiConsulta(200, "{\"estado\":\"RECHAZADO\",\"codigo\":\"RPI-X\"}");
        reloj.avanzar(Duration.ofSeconds(30));
        verificar.ejecutar().block();

        assertThat(obtener(r.get("id")).get("estado")).isEqualTo("RECHAZADA");
        assertThat(saldo("1001-2233-01")).isEqualByComparingTo("4500000.00");
    }

    @Test
    void notFoundAntesDe30MinutosMantieneEnVerificacionYDespuesReversa() {
        rpiNoRecibe();
        Map<String, Object> r = postOk(SUB_ANA, "k-v3", "1001-2233-01", "0051", "4455667788", "CC 80221453",
                "500000.00");
        rpiConsulta(404, "{}");

        reloj.avanzar(Duration.ofMinutes(10));
        verificar.ejecutar().block();
        assertThat(obtener(r.get("id")).get("estado")).isEqualTo("EN_VERIFICACION");
        assertThat(saldo("1001-2233-01")).isEqualByComparingTo("3999200.00");

        reloj.avanzar(Duration.ofMinutes(21));
        verificar.ejecutar().block();
        assertThat(obtener(r.get("id")).get("estado")).isEqualTo("REVERSADA");
        assertThat(saldo("1001-2233-01")).isEqualByComparingTo("4500000.00");
        // El barrido nunca reenvía el pago: solo se hicieron los 2 intentos iniciales.
        RPI.verify(2, postRequestedFor(urlEqualTo("/rpi/v2/pagos")));
        RPI.verify(getRequestedFor(urlPathMatching("/rpi/v2/pagos/.*")));
    }

    @Test
    void rpiLentaMasDeLoQueEsperaElCanalDevuelveRecibidaYLuegoSeResuelve() {
        RPI.stubFor(post(urlEqualTo("/rpi/v2/pagos")).willReturn(aResponse().withStatus(200)
                .withHeader("Content-Type", "application/json").withFixedDelay(4000)
                .withBody("{\"estado\":\"ACEPTADO\",\"codigo\":\"OK\",\"id_rpi\":\"RPI-L\"}")));

        Map<String, Object> r = postOk(SUB_ANA, "k-lenta", "1001-2233-01", "0051", "4455667788", "CC 80221453",
                "500000.00");
        assertThat(r.get("estado")).isEqualTo("RECIBIDA");

        await().atMost(Duration.ofSeconds(10)).untilAsserted(
                () -> assertThat(obtener(r.get("id")).get("estado")).isEqualTo("ACEPTADA"));
    }

    // ---- Extracto ----

    @Test
    void extractoPaginaConKeysetYNoRepiteNiPierdeMovimientos() {
        rpiAcepta();
        for (int i = 0; i < 5; i++) {
            postOk(SUB_ANA, "k-ext-" + i, "1001-2233-01", "0051", "4455667788", "CC 80221453", "1000");
        }
        String auth = "Bearer " + token(SUB_ANA);
        @SuppressWarnings("unchecked")
        Map<String, Object> p1 = web.get()
                .uri("/v1/cuentas/1001-2233-01/movimientos?desde=2026-11-01&hasta=2026-11-30&limite=4")
                .header("Authorization", auth).exchange().expectStatus().isOk()
                .expectBody(Map.class).returnResult().getResponseBody();
        assertThat((java.util.List<?>) p1.get("movimientos")).hasSize(4);
        String cursor = (String) p1.get("siguiente_cursor");
        assertThat(cursor).isNotBlank();

        @SuppressWarnings("unchecked")
        Map<String, Object> p2 = web.get()
                .uri("/v1/cuentas/1001-2233-01/movimientos?desde=2026-11-01&hasta=2026-11-30&limite=4&cursor="
                        + cursor)
                .header("Authorization", auth).exchange().expectStatus().isOk()
                .expectBody(Map.class).returnResult().getResponseBody();
        assertThat((java.util.List<?>) p2.get("movimientos")).hasSize(1);
        assertThat(p2.get("siguiente_cursor")).isNull();

        // Cuenta exenta bajo el tope: un movimiento por débito, sin GMF.
        assertThat(contar("SELECT count(*) FROM movimientos")).isEqualTo(5);
    }

    @Test
    void extractoDeCuentaAjenaEs403() {
        web.get().uri("/v1/cuentas/1001-2233-01/movimientos?desde=2026-11-01&hasta=2026-11-30")
                .header("Authorization", "Bearer " + token("CC 41922310")).exchange().expectStatus().isForbidden();
    }
}
