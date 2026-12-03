package com.baf.transferencias.domain.model;

import com.baf.transferencias.domain.valueobject.DocumentoCliente;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Cuenta de origen. Concentra las reglas que dependen de su estado: titularidad, saldo, tope diario,
 * GMF y reversos. Se modifica solo con la fila bloqueada (ver CuentaRepository.buscarPorIdParaActualizar).
 */
public class Cuenta {

    public static final BigDecimal TOPE_EXENTO_MENSUAL = new BigDecimal("17500000.00");
    private static final BigDecimal TASA_GMF = new BigDecimal("0.004");

    private final String id;
    private final DocumentoCliente titular;
    private final TipoCuenta tipo;
    private final EstadoCuenta estado;
    private final boolean exentaGmf;
    private final BigDecimal topeDiario;
    private BigDecimal saldoDisponible;
    private BigDecimal acumuladoExentoMes;
    private YearMonth mesAcumulado;
    private BigDecimal acumuladoDia;
    private LocalDate diaAcumulado;

    public Cuenta(String id, DocumentoCliente titular, TipoCuenta tipo, EstadoCuenta estado,
                  BigDecimal saldoDisponible, boolean exentaGmf, BigDecimal acumuladoExentoMes,
                  YearMonth mesAcumulado, BigDecimal topeDiario, BigDecimal acumuladoDia,
                  LocalDate diaAcumulado) {
        this.id = Objects.requireNonNull(id);
        this.titular = Objects.requireNonNull(titular);
        this.tipo = Objects.requireNonNull(tipo);
        this.estado = Objects.requireNonNull(estado);
        this.saldoDisponible = escala(saldoDisponible);
        this.exentaGmf = exentaGmf;
        this.acumuladoExentoMes = escala(acumuladoExentoMes);
        this.mesAcumulado = Objects.requireNonNull(mesAcumulado);
        this.topeDiario = escala(topeDiario);
        this.acumuladoDia = escala(acumuladoDia);
        this.diaAcumulado = Objects.requireNonNull(diaAcumulado);
    }

    public boolean esTitular(DocumentoCliente documento) {
        return titular.equals(documento);
    }

    /** Primera regla que impide el débito, o vacío si procede. Orden: estado, tope diario, saldo (con GMF). */
    public Optional<MotivoRechazo> validarDebito(BigDecimal monto, LocalDate hoy) {
        if (estado != EstadoCuenta.ACTIVA) {
            return Optional.of(MotivoRechazo.CUENTA_BLOQUEADA);
        }
        if (acumuladoDiaEn(hoy).add(monto).compareTo(topeDiario) > 0) {
            return Optional.of(MotivoRechazo.TOPE_DIARIO_EXCEDIDO);
        }
        if (monto.add(calcularGmf(monto, hoy)).compareTo(saldoDisponible) > 0) {
            return Optional.of(MotivoRechazo.SALDO_INSUFICIENTE);
        }
        return Optional.empty();
    }

    /**
     * 4 por mil sobre la base gravada, redondeado al peso (HALF_UP). En cuentas exentas la base es solo
     * la parte del débito que excede el tope mensual acumulado.
     */
    public BigDecimal calcularGmf(BigDecimal monto, LocalDate hoy) {
        BigDecimal base = monto;
        if (exentaGmf) {
            BigDecimal exceso = acumuladoExentoEn(hoy).add(monto).subtract(TOPE_EXENTO_MENSUAL);
            base = exceso.max(BigDecimal.ZERO).min(monto);
        }
        return escala(base.multiply(TASA_GMF).setScale(0, RoundingMode.HALF_UP));
    }

    /** Aplica el débito y el GMF. Falla rápido si la solicitud no fue validada antes. */
    public ResultadoDebito aplicarDebito(UUID transferenciaId, String referencia, BigDecimal monto,
                                         LocalDate hoy, Instant ahora) {
        validarDebito(monto, hoy).ifPresent(motivo -> {
            throw new IllegalStateException("Débito no permitido: " + motivo);
        });
        BigDecimal gmf = calcularGmf(monto, hoy);
        reiniciarPeriodos(hoy);

        List<Movimiento> movimientos = new ArrayList<>(2);
        saldoDisponible = saldoDisponible.subtract(monto);
        movimientos.add(movimiento(transferenciaId, TipoMovimiento.DEBITO_TRANSFERENCIA, hoy,
                monto.negate(), referencia, ahora));
        if (gmf.signum() > 0) {
            saldoDisponible = saldoDisponible.subtract(gmf);
            movimientos.add(movimiento(transferenciaId, TipoMovimiento.GMF, hoy, gmf.negate(), referencia, ahora));
        }
        acumuladoDia = acumuladoDia.add(monto);
        if (exentaGmf) {
            acumuladoExentoMes = acumuladoExentoMes.add(monto);
        }
        return new ResultadoDebito(gmf, List.copyOf(movimientos));
    }

    /** Devuelve débito y GMF en un solo REVERSO y libera los acumulados si siguen en el mismo periodo. */
    public Movimiento aplicarReverso(UUID transferenciaId, String referencia, BigDecimal monto, BigDecimal gmf,
                                     LocalDate fechaContableTransferencia, LocalDate hoy, Instant ahora) {
        BigDecimal devolucion = escala(monto.add(gmf));
        saldoDisponible = saldoDisponible.add(devolucion);
        if (fechaContableTransferencia.equals(diaAcumulado)) {
            acumuladoDia = acumuladoDia.subtract(monto).max(BigDecimal.ZERO);
        }
        if (exentaGmf && YearMonth.from(fechaContableTransferencia).equals(mesAcumulado)) {
            acumuladoExentoMes = acumuladoExentoMes.subtract(monto).max(BigDecimal.ZERO);
        }
        return movimiento(transferenciaId, TipoMovimiento.REVERSO, hoy, devolucion, referencia, ahora);
    }

    private Movimiento movimiento(UUID transferenciaId, TipoMovimiento tipo, LocalDate fecha, BigDecimal valor,
                                  String referencia, Instant ahora) {
        return new Movimiento(null, id, transferenciaId, tipo, fecha, escala(valor), saldoDisponible,
                referencia, ahora);
    }

    private BigDecimal acumuladoDiaEn(LocalDate hoy) {
        return hoy.equals(diaAcumulado) ? acumuladoDia : BigDecimal.ZERO;
    }

    private BigDecimal acumuladoExentoEn(LocalDate hoy) {
        return YearMonth.from(hoy).equals(mesAcumulado) ? acumuladoExentoMes : BigDecimal.ZERO;
    }

    private void reiniciarPeriodos(LocalDate hoy) {
        if (!hoy.equals(diaAcumulado)) {
            diaAcumulado = hoy;
            acumuladoDia = escala(BigDecimal.ZERO);
        }
        if (!YearMonth.from(hoy).equals(mesAcumulado)) {
            mesAcumulado = YearMonth.from(hoy);
            acumuladoExentoMes = escala(BigDecimal.ZERO);
        }
    }

    private static BigDecimal escala(BigDecimal valor) {
        return valor.setScale(2, RoundingMode.HALF_UP);
    }

    public String id() {
        return id;
    }

    public DocumentoCliente titular() {
        return titular;
    }

    public TipoCuenta tipo() {
        return tipo;
    }

    public EstadoCuenta estado() {
        return estado;
    }

    public boolean exentaGmf() {
        return exentaGmf;
    }

    public BigDecimal topeDiario() {
        return topeDiario;
    }

    public BigDecimal saldoDisponible() {
        return saldoDisponible;
    }

    public BigDecimal acumuladoExentoMes() {
        return acumuladoExentoMes;
    }

    public YearMonth mesAcumulado() {
        return mesAcumulado;
    }

    public BigDecimal acumuladoDia() {
        return acumuladoDia;
    }

    public LocalDate diaAcumulado() {
        return diaAcumulado;
    }
}
