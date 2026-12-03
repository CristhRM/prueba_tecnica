package com.baf.transferencias.domain.model;

import com.baf.transferencias.domain.exception.TransicionInvalidaException;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;

/**
 * Orden de transferencia y su ciclo de vida. Solo guarda el documento y la cuenta destino cifrados
 * (y la cuenta enmascarada para responder); el valor completo viaja a la RPI desde memoria.
 */
public class Transferencia {

    private final UUID id;
    private final String cuentaOrigen;
    private final String bancoDestino;
    private final String cuentaDestinoMascara;
    private final String cuentaDestinoCifrada;
    private final String documentoDestinoCifrado;
    private final BigDecimal monto;
    private final String concepto;
    private final String referenciaRpi;
    private final LocalDate fechaContable;
    private final Instant creadaEn;
    private BigDecimal gmf;
    private EstadoTransferencia estado;
    private String codigoMotivo;
    private String idRpi;
    private Instant verificarDespuesDe;

    public Transferencia(UUID id, String cuentaOrigen, String bancoDestino, String cuentaDestinoMascara,
                         String cuentaDestinoCifrada, String documentoDestinoCifrado, BigDecimal monto,
                         BigDecimal gmf, String concepto, EstadoTransferencia estado, String codigoMotivo,
                         String referenciaRpi, String idRpi, LocalDate fechaContable, Instant creadaEn,
                         Instant verificarDespuesDe) {
        this.id = id;
        this.cuentaOrigen = cuentaOrigen;
        this.bancoDestino = bancoDestino;
        this.cuentaDestinoMascara = cuentaDestinoMascara;
        this.cuentaDestinoCifrada = cuentaDestinoCifrada;
        this.documentoDestinoCifrado = documentoDestinoCifrado;
        this.monto = monto;
        this.gmf = gmf;
        this.concepto = concepto;
        this.estado = estado;
        this.codigoMotivo = codigoMotivo;
        this.referenciaRpi = referenciaRpi;
        this.idRpi = idRpi;
        this.fechaContable = fechaContable;
        this.creadaEn = creadaEn;
        this.verificarDespuesDe = verificarDespuesDe;
    }

    /** La referencia RPI deriva del id (BAF + 32 hex = 35 caracteres, el máximo del contrato): única y reproducible. */
    public static Transferencia recibida(UUID id, String cuentaOrigen, String bancoDestino,
                                         String cuentaDestinoMascara, String cuentaDestinoCifrada,
                                         String documentoDestinoCifrado, BigDecimal monto, String concepto,
                                         LocalDate fechaContable, Instant creadaEn, Instant verificarDespuesDe) {
        String referencia = "BAF" + id.toString().replace("-", "");
        return new Transferencia(id, cuentaOrigen, bancoDestino, cuentaDestinoMascara, cuentaDestinoCifrada,
                documentoDestinoCifrado, monto, BigDecimal.ZERO.setScale(2), concepto,
                EstadoTransferencia.RECIBIDA, null, referencia, null, fechaContable, creadaEn,
                verificarDespuesDe);
    }

    public void registrarGmf(BigDecimal valor) {
        this.gmf = valor;
    }

    public void aceptar(String idRpi) {
        transicionar(EstadoTransferencia.ACEPTADA);
        this.idRpi = idRpi;
        this.codigoMotivo = null;
    }

    public void rechazar(String codigoMotivo) {
        transicionar(EstadoTransferencia.RECHAZADA);
        this.codigoMotivo = Objects.requireNonNull(codigoMotivo);
    }

    public void enVerificacion(Instant proximaVerificacion) {
        transicionar(EstadoTransferencia.EN_VERIFICACION);
        this.verificarDespuesDe = proximaVerificacion;
    }

    /** Reverso por falta de registro en la RPI. El rechazo de la RPI usa rechazar(). */
    public void reversar(String codigoMotivo) {
        transicionar(EstadoTransferencia.REVERSADA);
        this.codigoMotivo = Objects.requireNonNull(codigoMotivo);
    }

    /** True si ya pasó la ventana desde fecha_hora del pago y la RPI sigue sin conocer la referencia. */
    public boolean ventanaSinRegistroVencida(Instant ahora, Duration ventana) {
        return !ahora.isBefore(creadaEn.plus(ventana));
    }

    public boolean estaPendiente() {
        return estado.esPendiente();
    }

    private void transicionar(EstadoTransferencia destino) {
        if (!estado.permite(destino)) {
            throw new TransicionInvalidaException(estado, destino);
        }
        this.estado = destino;
        if (!destino.esPendiente()) {
            this.verificarDespuesDe = null;
        }
    }

    public UUID id() {
        return id;
    }

    public String cuentaOrigen() {
        return cuentaOrigen;
    }

    public String bancoDestino() {
        return bancoDestino;
    }

    public String cuentaDestinoMascara() {
        return cuentaDestinoMascara;
    }

    public String cuentaDestinoCifrada() {
        return cuentaDestinoCifrada;
    }

    public String documentoDestinoCifrado() {
        return documentoDestinoCifrado;
    }

    public BigDecimal monto() {
        return monto;
    }

    public BigDecimal gmf() {
        return gmf;
    }

    public String concepto() {
        return concepto;
    }

    public EstadoTransferencia estado() {
        return estado;
    }

    public String codigoMotivo() {
        return codigoMotivo;
    }

    public String referenciaRpi() {
        return referenciaRpi;
    }

    public String idRpi() {
        return idRpi;
    }

    public LocalDate fechaContable() {
        return fechaContable;
    }

    public Instant creadaEn() {
        return creadaEn;
    }

    public Instant verificarDespuesDe() {
        return verificarDespuesDe;
    }
}
