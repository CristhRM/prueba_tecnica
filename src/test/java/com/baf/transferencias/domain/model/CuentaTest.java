package com.baf.transferencias.domain.model;

import com.baf.transferencias.domain.valueobject.DocumentoCliente;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CuentaTest {

    private static final LocalDate HOY = LocalDate.of(2026, 11, 2);
    private static final Instant AHORA = Instant.parse("2026-11-02T15:00:00Z");
    private static final DocumentoCliente TITULAR = new DocumentoCliente("CC 1094887321");

    private static BigDecimal d(String v) {
        return new BigDecimal(v);
    }

    private static Cuenta cuenta(EstadoCuenta estado, String saldo, boolean exenta, String acumuladoExento,
                                 String tope) {
        return new Cuenta("1001-2233-01", TITULAR, TipoCuenta.AHORROS, estado, d(saldo), exenta,
                d(acumuladoExento), YearMonth.of(2026, 11), d(tope), BigDecimal.ZERO, HOY);
    }

    @Test
    void titularidadSeComparaPorDocumentoNormalizado() {
        Cuenta c = cuenta(EstadoCuenta.ACTIVA, "100", false, "0", "1000");
        assertThat(c.esTitular(new DocumentoCliente(" cc  1094887321 "))).isTrue();
        assertThat(c.esTitular(new DocumentoCliente("CC 41922310"))).isFalse();
    }

    @Test
    void cuentaBloqueadaNoAdmiteDebitos() {
        Cuenta c = cuenta(EstadoCuenta.BLOQUEADA, "1000000", false, "0", "5000000");
        assertThat(c.validarDebito(d("1"), HOY)).contains(MotivoRechazo.CUENTA_BLOQUEADA);
    }

    @Test
    void gmfCuentaNoExentaEsCuatroPorMil() {
        Cuenta c = cuenta(EstadoCuenta.ACTIVA, "5000000", false, "0", "10000000");
        assertThat(c.calcularGmf(d("200000"), HOY)).isEqualByComparingTo("800");
    }

    @Test
    void gmfSeRedondeaAlPesoConFraccionDeMedioHaciaArriba() {
        Cuenta c = cuenta(EstadoCuenta.ACTIVA, "5000000", false, "0", "10000000");
        assertThat(c.calcularGmf(d("125"), HOY)).isEqualByComparingTo("1");
        assertThat(c.calcularGmf(d("1000.50"), HOY)).isEqualByComparingTo("4");
    }

    @Test
    void cuentaExentaNoPagaGmfDentroDelTope() {
        Cuenta c = cuenta(EstadoCuenta.ACTIVA, "5000000", true, "0", "10000000");
        assertThat(c.calcularGmf(d("1000000"), HOY)).isEqualByComparingTo("0");
    }

    @Test
    void cuentaExentaPagaGmfSoloSobreElExcesoDelTope() {
        Cuenta c = cuenta(EstadoCuenta.ACTIVA, "9800000", true, "17200000", "10000000");
        // 17,2M + 1M = 18,2M: exceden 700.000 -> 4 por mil = 2.800
        assertThat(c.calcularGmf(d("1000000"), HOY)).isEqualByComparingTo("2800");
    }

    @Test
    void cuentaExentaConTopeYaSuperadoPagaGmfSobreTodoElMonto() {
        Cuenta c = cuenta(EstadoCuenta.ACTIVA, "9800000", true, "17500000", "10000000");
        assertThat(c.calcularGmf(d("1000000"), HOY)).isEqualByComparingTo("4000");
    }

    @Test
    void acumuladoExentoDeOtroMesNoCuenta() {
        Cuenta c = new Cuenta("x", TITULAR, TipoCuenta.AHORROS, EstadoCuenta.ACTIVA, d("5000000"), true,
                d("17500000"), YearMonth.of(2026, 10), d("10000000"), BigDecimal.ZERO, HOY);
        assertThat(c.calcularGmf(d("1000000"), HOY)).isEqualByComparingTo("0");
    }

    @Test
    void saldoDebeCubrirMontoMasGmf() {
        Cuenta c = cuenta(EstadoCuenta.ACTIVA, "200000", false, "0", "10000000");
        assertThat(c.validarDebito(d("200000"), HOY)).contains(MotivoRechazo.SALDO_INSUFICIENTE);
        assertThat(c.validarDebito(d("199200"), HOY)).isEmpty();
    }

    @Test
    void elTopeDiarioIncluyeElMontoPeroNoElGmf() {
        Cuenta c = cuenta(EstadoCuenta.ACTIVA, "20000000", false, "0", "10000000");
        assertThat(c.validarDebito(d("10000000"), HOY)).isEmpty();
        assertThat(c.validarDebito(d("10000000.01"), HOY)).contains(MotivoRechazo.TOPE_DIARIO_EXCEDIDO);
    }

    @Test
    void elTopeDiarioAcumulaDebitosDelMismoDia() {
        Cuenta c = cuenta(EstadoCuenta.ACTIVA, "20000000", false, "0", "10000000");
        c.aplicarDebito(UUID.randomUUID(), "REF1", d("6000000"), HOY, AHORA);
        assertThat(c.validarDebito(d("4000001"), HOY)).contains(MotivoRechazo.TOPE_DIARIO_EXCEDIDO);
        assertThat(c.validarDebito(d("4000000"), HOY)).isEmpty();
    }

    @Test
    void elTopeDiarioSeReiniciaAlCambiarElDia() {
        Cuenta c = cuenta(EstadoCuenta.ACTIVA, "20000000", false, "0", "10000000");
        c.aplicarDebito(UUID.randomUUID(), "REF1", d("10000000"), HOY, AHORA);
        assertThat(c.validarDebito(d("1"), HOY)).contains(MotivoRechazo.TOPE_DIARIO_EXCEDIDO);
        assertThat(c.validarDebito(d("1"), HOY.plusDays(1))).isEmpty();
    }

    @Test
    void aplicarDebitoGeneraDebitoYGmfComoMovimientosSeparados() {
        Cuenta c = cuenta(EstadoCuenta.ACTIVA, "4500000", false, "0", "10000000");
        ResultadoDebito r = c.aplicarDebito(UUID.randomUUID(), "REF1", d("200000"), HOY, AHORA);

        assertThat(r.gmf()).isEqualByComparingTo("800");
        assertThat(r.movimientos()).extracting(Movimiento::tipo)
                .containsExactly(TipoMovimiento.DEBITO_TRANSFERENCIA, TipoMovimiento.GMF);
        assertThat(r.movimientos().get(0).valor()).isEqualByComparingTo("-200000");
        assertThat(r.movimientos().get(1).valor()).isEqualByComparingTo("-800");
        assertThat(c.saldoDisponible()).isEqualByComparingTo("4299200");
        assertThat(r.movimientos().get(1).saldoPosterior()).isEqualByComparingTo("4299200");
    }

    @Test
    void sinGmfNoSeGeneraMovimientoGmf() {
        Cuenta c = cuenta(EstadoCuenta.ACTIVA, "5000000", true, "0", "10000000");
        ResultadoDebito r = c.aplicarDebito(UUID.randomUUID(), "REF1", d("100000"), HOY, AHORA);
        assertThat(r.movimientos()).hasSize(1);
    }

    @Test
    void aplicarDebitoNoPermitidoFallaRapido() {
        Cuenta c = cuenta(EstadoCuenta.ACTIVA, "100", false, "0", "10000000");
        assertThatThrownBy(() -> c.aplicarDebito(UUID.randomUUID(), "REF1", d("1000"), HOY, AHORA))
                .isInstanceOf(IllegalStateException.class);
        assertThat(c.saldoDisponible()).isEqualByComparingTo("100");
    }

    @Test
    void reversoDevuelveMontoYGmfYLiberaAcumulados() {
        Cuenta c = cuenta(EstadoCuenta.ACTIVA, "4500000", false, "0", "10000000");
        UUID id = UUID.randomUUID();
        ResultadoDebito r = c.aplicarDebito(id, "REF1", d("200000"), HOY, AHORA);

        Movimiento reverso = c.aplicarReverso(id, "REF1", d("200000"), r.gmf(), HOY, HOY, AHORA);

        assertThat(reverso.tipo()).isEqualTo(TipoMovimiento.REVERSO);
        assertThat(reverso.valor()).isEqualByComparingTo("200800");
        assertThat(c.saldoDisponible()).isEqualByComparingTo("4500000");
        assertThat(c.acumuladoDia()).isEqualByComparingTo("0");
    }
}
