package com.baf.transferencias.api;

import com.baf.transferencias.support.IntegracionBase;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Rendimiento del extracto de una cuenta de recaudo con 1,2 millones de movimientos en el mes.
 * Se ejecuta con: gradlew performanceTest. Demuestra que el tiempo NO crece con la profundidad (keyset)
 * y lo contrasta con OFFSET, que es lo que provocó el incidente.
 */
@Tag("performance")
class MovimientosPerformanceTest extends IntegracionBase {

    private static final String CUENTA = "1001-7700-90";
    private static final String SUB = "NIT 900488123-4";
    private static final int TOTAL = 1_200_000;
    private static final int MUESTRAS = 100;

    @Test
    void extractoPaginadoConKeysetCumpleP95Menor300msEnCuentaDeRecaudo() {
        sembrar();

        // Recorre 100 páginas de 200 siguiendo el cursor: el costo por página debe ser constante.
        List<Long> tiempos = new ArrayList<>();
        String cursor = null;
        for (int i = 0; i < MUESTRAS; i++) {
            String uri = "/v1/cuentas/" + CUENTA + "/movimientos?desde=2026-11-01&hasta=2026-11-30&limite=200"
                    + (cursor == null ? "" : "&cursor=" + cursor);
            long t0 = System.nanoTime();
            @SuppressWarnings("unchecked")
            Map<String, Object> pagina = web.get().uri(uri).header("Authorization", "Bearer " + token(SUB))
                    .exchange().expectStatus().isOk().expectBody(Map.class).returnResult().getResponseBody();
            tiempos.add((System.nanoTime() - t0) / 1_000_000);
            cursor = (String) pagina.get("siguiente_cursor");
            assertThat(cursor).isNotNull();
        }
        long p95 = percentil(tiempos, 95);
        System.out.printf("KEYSET  p50=%d ms p95=%d ms max=%d ms (%d páginas de 200 sobre %d movimientos)%n",
                percentil(tiempos, 50), p95, Collections.max(tiempos), MUESTRAS, TOTAL);
        System.out.println("EXPLAIN keyset:\n" + explain("""
                SELECT id FROM movimientos WHERE cuenta_id = '%s' AND fecha_contable BETWEEN '2026-11-01' AND '2026-11-30'
                AND (fecha_contable, id) < ('2026-11-15', 600000)
                ORDER BY fecha_contable DESC, id DESC LIMIT 201""".formatted(CUENTA)));
        assertThat(p95).as("p95 keyset").isLessThan(300);

        // Contraste: OFFSET profundo (página 5000 de 200) sobre el mismo índice.
        long t0 = System.nanoTime();
        db.sql("SELECT id FROM movimientos WHERE cuenta_id = :c ORDER BY fecha_contable DESC, id DESC "
                        + "LIMIT 200 OFFSET 1000000").bind("c", CUENTA).fetch().all().collectList().block();
        System.out.printf("OFFSET 1.000.000 (contraste): %d ms%n", (System.nanoTime() - t0) / 1_000_000);
    }

    private void sembrar() {
        db.sql("""
                INSERT INTO transferencias (id, cuenta_origen, banco_destino, cuenta_destino_mascara, cuenta_destino_cifrada,
                    documento_destino_cifrado, monto, estado, referencia_rpi, fecha_contable, creada_en)
                VALUES (:id, :c, '0051', 'XXXX7788', 'x', 'x', 1, 'ACEPTADA', 'BAFPERF', DATE '2026-11-01', now())""")
                .bind("id", UUID.randomUUID()).bind("c", CUENTA).then().block();
        for (int i = 0; i < TOTAL / 100_000; i++) {
            db.sql("""
                INSERT INTO movimientos (cuenta_id, transferencia_id, tipo, fecha_contable, valor, saldo_posterior,
                    referencia, creado_en)
                SELECT :c, (SELECT id FROM transferencias LIMIT 1), 'DEBITO_TRANSFERENCIA',
                       DATE '2026-11-01' + (g % 30)::int, 1000, 1000000, 'BAFPERF', now()
                FROM generate_series(1, 100000) g""").bind("c", CUENTA).then().block();
        }
        db.sql("ANALYZE movimientos").then().block();
    }

    private String explain(String sql) {
        return String.join("\n", db.sql("EXPLAIN (ANALYZE, BUFFERS) " + sql)
                .map((row, meta) -> row.get(0, String.class)).all().collectList().block());
    }

    private static long percentil(List<Long> valores, int p) {
        List<Long> ordenados = new ArrayList<>(valores);
        Collections.sort(ordenados);
        return ordenados.get((int) Math.ceil(p / 100.0 * ordenados.size()) - 1);
    }
}
