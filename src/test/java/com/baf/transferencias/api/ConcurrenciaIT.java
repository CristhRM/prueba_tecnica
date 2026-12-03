package com.baf.transferencias.api;

import com.baf.transferencias.support.IntegracionBase;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.Collectors;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

/** Garantías de dinero: ningún doble gasto, ningún débito perdido, una sola ejecución por llave. */
class ConcurrenciaIT extends IntegracionBase {

    private static final String SUB = "CC 1094887321";
    private static final String CUENTA = "1001-2233-02";

    @SuppressWarnings("unchecked")
    private <T> List<T> enParalelo(int hilos, java.util.function.IntFunction<Callable<T>> tareas) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(hilos);
        CountDownLatch salida = new CountDownLatch(1);
        try {
            List<Future<T>> futuros = new ArrayList<>();
            for (int i = 0; i < hilos; i++) {
                Callable<T> tarea = tareas.apply(i);
                futuros.add(pool.submit(() -> {
                    salida.await();
                    return tarea.call();
                }));
            }
            salida.countDown();
            List<T> resultados = new ArrayList<>();
            for (Future<T> f : futuros) {
                resultados.add(f.get());
            }
            return resultados;
        } finally {
            pool.shutdownNow();
        }
    }

    private static void rpiAcepta() {
        RPI.stubFor(post(urlEqualTo("/rpi/v2/pagos")).willReturn(aResponse().withStatus(200)
                .withHeader("Content-Type", "application/json")
                .withBody("{\"estado\":\"ACEPTADO\",\"codigo\":\"OK\",\"id_rpi\":\"RPI-C\"}")));
    }

    @Test
    void veinteDebitosSimultaneosSobreUnaCuentaConSaldoParaNueveAceptanExactamenteNueve() throws Exception {
        rpiAcepta();
        // Saldo 1.000.000; cada débito consume 100.000 + 400 de GMF => caben exactamente 9.
        List<Map<String, Object>> respuestas = enParalelo(20, i -> () ->
                transferir(SUB, "k-conc-" + i, CUENTA, "0013", "009988776611", "CC 1020304050", "100000.00")
                        .expectStatus().isAccepted().expectBody(Map.class).returnResult().getResponseBody());

        Map<String, Long> porEstado = respuestas.stream()
                .collect(Collectors.groupingBy(r -> (String) r.get("estado"), Collectors.counting()));
        assertThat(porEstado).containsEntry("ACEPTADA", 9L).containsEntry("RECHAZADA", 11L);

        assertThat(saldo(CUENTA)).isEqualByComparingTo("96400.00");
        assertThat(contar("SELECT count(*) FROM movimientos WHERE tipo = 'DEBITO_TRANSFERENCIA'")).isEqualTo(9);
        assertThat(contar("SELECT count(*) FROM movimientos WHERE tipo = 'GMF'")).isEqualTo(9);
        // El saldo se reconstruye exactamente con los movimientos: nada perdido ni duplicado.
        BigDecimal suma = db.sql("SELECT COALESCE(SUM(valor), 0) FROM movimientos WHERE cuenta_id = :c")
                .bind("c", CUENTA).map((row, meta) -> row.get(0, BigDecimal.class)).one().block();
        assertThat(new BigDecimal("1000000.00").add(suma)).isEqualByComparingTo(saldo(CUENTA));
    }

    @Test
    void mismaLlaveEnDiezPeticionesSimultaneasDebitaUnaSolaVez() throws Exception {
        rpiAcepta();
        List<Map<String, Object>> respuestas = enParalelo(10, i -> () ->
                transferir(SUB, "k-misma", CUENTA, "0013", "009988776611", "CC 1020304050", "100000.00")
                        .expectStatus().isAccepted().expectBody(Map.class).returnResult().getResponseBody());

        assertThat(respuestas.stream().map(r -> r.get("id")).distinct()).hasSize(1);
        assertThat(contar("SELECT count(*) FROM transferencias")).isEqualTo(1);
        assertThat(contar("SELECT count(*) FROM movimientos WHERE tipo = 'DEBITO_TRANSFERENCIA'")).isEqualTo(1);
        assertThat(saldo(CUENTA)).isEqualByComparingTo("899600.00");
    }
}
