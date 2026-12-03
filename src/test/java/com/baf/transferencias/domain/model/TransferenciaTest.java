package com.baf.transferencias.domain.model;

import com.baf.transferencias.domain.exception.TransicionInvalidaException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TransferenciaTest {

    private static final Instant CREADA = Instant.parse("2026-11-02T15:00:00Z");

    private static Transferencia nueva() {
        return Transferencia.recibida(UUID.randomUUID(), "1001-2233-01", "0001", "XXXX4321", "c", "d",
                new BigDecimal("1000.00"), "pago", LocalDate.of(2026, 11, 2), CREADA, CREADA.plusSeconds(60));
    }

    @Test
    void nuevaTransferenciaEstaRecibidaYLaReferenciaTiene35Caracteres() {
        Transferencia t = nueva();
        assertThat(t.estado()).isEqualTo(EstadoTransferencia.RECIBIDA);
        assertThat(t.referenciaRpi()).hasSize(35).startsWith("BAF");
    }

    @Test
    void aceptadaEsTerminalYGuardaIdRpi() {
        Transferencia t = nueva();
        t.aceptar("RPI-1");
        assertThat(t.estado()).isEqualTo(EstadoTransferencia.ACEPTADA);
        assertThat(t.idRpi()).isEqualTo("RPI-1");
        assertThat(t.verificarDespuesDe()).isNull();
    }

    @Test
    void enVerificacionPuedeResolverseEnAceptadaRechazadaOReversada() {
        Transferencia a = nueva();
        a.enVerificacion(CREADA.plusSeconds(15));
        a.aceptar("X");
        assertThat(a.estado()).isEqualTo(EstadoTransferencia.ACEPTADA);

        Transferencia b = nueva();
        b.enVerificacion(CREADA.plusSeconds(15));
        b.rechazar("RPI-RECH");
        assertThat(b.estado()).isEqualTo(EstadoTransferencia.RECHAZADA);

        Transferencia c = nueva();
        c.enVerificacion(CREADA.plusSeconds(15));
        c.reversar("SIN_REGISTRO_RPI");
        assertThat(c.estado()).isEqualTo(EstadoTransferencia.REVERSADA);
    }

    @ParameterizedTest
    @EnumSource(value = EstadoTransferencia.class, names = {"ACEPTADA", "RECHAZADA", "REVERSADA"})
    void losEstadosTerminalesNoTienenSalida(EstadoTransferencia terminal) {
        for (EstadoTransferencia destino : EstadoTransferencia.values()) {
            assertThat(terminal.permite(destino)).as("%s -> %s", terminal, destino).isFalse();
        }
    }

    @Test
    void unaAceptadaNoPuedeReversarseNiRechazarse() {
        Transferencia t = nueva();
        t.aceptar("X");
        assertThatThrownBy(() -> t.reversar("SIN_REGISTRO_RPI")).isInstanceOf(TransicionInvalidaException.class);
        assertThatThrownBy(() -> t.rechazar("X")).isInstanceOf(TransicionInvalidaException.class);
    }

    @Test
    void unaRechazadaNoPuedeAceptarse() {
        Transferencia t = nueva();
        t.rechazar("SALDO_INSUFICIENTE");
        assertThatThrownBy(() -> t.aceptar("X")).isInstanceOf(TransicionInvalidaException.class);
    }

    @Test
    void ventanaSinRegistroSeCumpleExactamenteALos30Minutos() {
        Transferencia t = nueva();
        Duration treinta = Duration.ofMinutes(30);
        assertThat(t.ventanaSinRegistroVencida(CREADA.plus(Duration.ofMinutes(29)).plusSeconds(59), treinta)).isFalse();
        assertThat(t.ventanaSinRegistroVencida(CREADA.plus(treinta), treinta)).isTrue();
    }
}
