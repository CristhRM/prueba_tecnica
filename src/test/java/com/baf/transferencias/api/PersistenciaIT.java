package com.baf.transferencias.api;

import com.baf.transferencias.domain.model.Cuenta;
import com.baf.transferencias.domain.model.Movimiento;
import com.baf.transferencias.domain.model.TipoMovimiento;
import com.baf.transferencias.domain.model.Transferencia;
import com.baf.transferencias.domain.repository.CuentaRepository;
import com.baf.transferencias.domain.repository.MovimientoRepository;
import com.baf.transferencias.domain.repository.MovimientoRepository.Cursor;
import com.baf.transferencias.domain.repository.TransferenciaRepository;
import com.baf.transferencias.support.IntegracionBase;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import reactor.core.publisher.Flux;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Persistencia contra PostgreSQL real: mapeo, restricciones, keyset y reclamación de pendientes. */
class PersistenciaIT extends IntegracionBase {

    private static final String CUENTA = "1001-2233-01";

    @Autowired
    private CuentaRepository cuentas;
    @Autowired
    private MovimientoRepository movimientos;
    @Autowired
    private TransferenciaRepository transferencias;

    private Transferencia nueva(Instant verificarDespuesDe) {
        return Transferencia.recibida(UUID.randomUUID(), CUENTA, "0051", "XXXX7788", "c", "d",
                new BigDecimal("1000.00"), "p", LocalDate.of(2026, 11, 2), INICIO, verificarDespuesDe);
    }

    @Test
    void cuentaSeGuardaYSeLeeConSusAcumulados() {
        Cuenta c = cuentas.buscarPorId(CUENTA).block();
        assertThat(c).isNotNull();
        assertThat(c.saldoDisponible()).isEqualByComparingTo("4500000");

        c.aplicarDebito(UUID.randomUUID(), "REF", new BigDecimal("1000.00"), LocalDate.of(2026, 11, 2), INICIO);
        cuentas.guardar(c).block();

        Cuenta releida = cuentas.buscarPorId(CUENTA).block();
        assertThat(releida.saldoDisponible()).isEqualByComparingTo(c.saldoDisponible());
        assertThat(releida.acumuladoDia()).isEqualByComparingTo("1000");
    }

    @Test
    void laBaseRechazaSaldoNegativoAunqueFalleLaLogicaDeNegocio() {
        assertThatThrownBy(() -> db.sql("UPDATE cuentas SET saldo_disponible = -1 WHERE id = :id")
                .bind("id", CUENTA).fetch().rowsUpdated().block())
                .hasMessageContaining("saldo_disponible");
    }

    @Test
    void keysetRecorreTodosLosMovimientosSinRepetirNiOmitirYDeMasRecienteAMasAntiguo() {
        Transferencia t = nueva(null);
        transferencias.insertar(t).block();
        List<Movimiento> lote = IntStream.range(0, 25).mapToObj(i -> new Movimiento(null, CUENTA, t.id(),
                TipoMovimiento.DEBITO_TRANSFERENCIA, LocalDate.of(2026, 11, 1 + (i % 3)),
                new BigDecimal("-10.00"), new BigDecimal("100.00"), "REF" + i, INICIO)).toList();
        movimientos.insertarTodos(lote).block();

        List<Long> vistos = new ArrayList<>();
        Cursor cursor = null;
        LocalDate fechaAnterior = null;
        while (true) {
            List<Movimiento> pagina = movimientos.buscarPagina(CUENTA, LocalDate.of(2026, 11, 1),
                    LocalDate.of(2026, 11, 30), cursor, 10).block();
            for (Movimiento m : pagina) {
                if (fechaAnterior != null) {
                    assertThat(m.fechaContable()).isBeforeOrEqualTo(fechaAnterior);
                }
                fechaAnterior = m.fechaContable();
                vistos.add(m.id());
            }
            if (pagina.size() < 10) {
                break;
            }
            Movimiento ultimo = pagina.get(pagina.size() - 1);
            cursor = new Cursor(ultimo.fechaContable(), ultimo.id());
        }
        assertThat(vistos).hasSize(25).doesNotHaveDuplicates();
    }

    @Test
    void reclamarPendientesNuncaEntregaLaMismaTransferenciaADosReclamantes() {
        List<Transferencia> creadas = IntStream.range(0, 30).mapToObj(i -> nueva(INICIO.minusSeconds(60))).toList();
        Flux.fromIterable(creadas).concatMap(transferencias::insertar).then().block();

        List<List<Transferencia>> reclamos = Flux.range(0, 4)
                .flatMap(i -> transferencias.reclamarPendientes(INICIO, 10, Duration.ofSeconds(60))
                        .collectList().subscribeOn(reactor.core.scheduler.Schedulers.parallel()))
                .collectList().block();

        Set<UUID> ids = new HashSet<>();
        int total = 0;
        for (List<Transferencia> reclamo : reclamos) {
            for (Transferencia t : reclamo) {
                total++;
                ids.add(t.id());
            }
        }
        assertThat(total).isEqualTo(30);
        assertThat(ids).hasSize(30);
        // Con el arrendamiento vigente, un nuevo barrido no encuentra nada.
        assertThat(transferencias.reclamarPendientes(INICIO, 10, Duration.ofSeconds(60)).collectList().block())
                .isEmpty();
    }
}
