package com.baf.transferencias.application.usecase;

import com.baf.transferencias.application.port.CifradorPort;
import com.baf.transferencias.application.port.ResultadoRpi;
import com.baf.transferencias.application.port.RpiPort;
import com.baf.transferencias.application.port.SolicitudPagoRpi;
import com.baf.transferencias.application.port.UnidadDeTrabajo;
import com.baf.transferencias.domain.exception.AccesoDenegadoException;
import com.baf.transferencias.domain.exception.IdempotencyKeyReutilizadaException;
import com.baf.transferencias.domain.model.EstadoTransferencia;
import com.baf.transferencias.domain.model.MotivoRechazo;
import com.baf.transferencias.domain.model.ResultadoDebito;
import com.baf.transferencias.domain.model.Transferencia;
import com.baf.transferencias.domain.repository.CuentaRepository;
import com.baf.transferencias.domain.repository.IdempotenciaRepository;
import com.baf.transferencias.domain.repository.MovimientoRepository;
import com.baf.transferencias.domain.repository.TransferenciaRepository;
import com.baf.transferencias.domain.valueobject.Enmascarado;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;

@Service
public class CrearTransferenciaUseCase {

    private static final Logger log = LoggerFactory.getLogger(CrearTransferenciaUseCase.class);

    private record Registro(Transferencia transferencia, boolean nueva) {
    }

    private final CuentaRepository cuentas;
    private final TransferenciaRepository transferencias;
    private final MovimientoRepository movimientos;
    private final IdempotenciaRepository idempotencia;
    private final RpiPort rpi;
    private final CifradorPort cifrador;
    private final UnidadDeTrabajo uow;
    private final ReversarTransferenciaUseCase reversar;
    private final TransicionesTransferencia transiciones;
    private final ParametrosTransferencia parametros;
    private final Clock reloj;

    public CrearTransferenciaUseCase(CuentaRepository cuentas, TransferenciaRepository transferencias,
                                     MovimientoRepository movimientos, IdempotenciaRepository idempotencia,
                                     RpiPort rpi, CifradorPort cifrador, UnidadDeTrabajo uow,
                                     ReversarTransferenciaUseCase reversar,
                                     TransicionesTransferencia transiciones,
                                     ParametrosTransferencia parametros, Clock reloj) {
        this.cuentas = cuentas;
        this.transferencias = transferencias;
        this.movimientos = movimientos;
        this.idempotencia = idempotencia;
        this.rpi = rpi;
        this.cifrador = cifrador;
        this.uow = uow;
        this.reversar = reversar;
        this.transiciones = transiciones;
        this.parametros = parametros;
        this.reloj = reloj;
    }

    public Mono<Transferencia> ejecutar(ComandoCrearTransferencia comando) {
        return verificarTitularidad(comando)
                .then(Mono.defer(() -> uow.ejecutar(registrar(comando))))
                .flatMap(registro -> registro.nueva() && registro.transferencia().estado() == EstadoTransferencia.RECIBIDA
                        ? enviarYEsperar(registro.transferencia(), comando)
                        : Mono.just(registro.transferencia()));
    }

    /** Falla rápido y sin consumir la llave de idempotencia. Cuenta inexistente = no titular (no se enumeran cuentas). */
    private Mono<Void> verificarTitularidad(ComandoCrearTransferencia comando) {
        return cuentas.buscarPorId(comando.cuentaOrigen())
                .filter(cuenta -> cuenta.esTitular(comando.solicitante()))
                .switchIfEmpty(Mono.error(new AccesoDenegadoException()))
                .then();
    }

    /** Transacción corta: llave + débito + transferencia + movimientos. Sin llamadas externas. */
    private Mono<Registro> registrar(ComandoCrearTransferencia comando) {
        UUID id = UUID.randomUUID();
        String huella = cifrador.huella(comando.firma());
        return idempotencia.registrar(comando.cuentaOrigen(), comando.idempotencyKey(), huella, id)
                .flatMap(nueva -> nueva ? crear(comando, id) : recuperar(comando, huella));
    }

    private Mono<Registro> crear(ComandoCrearTransferencia comando, UUID id) {
        return cuentas.buscarPorIdParaActualizar(comando.cuentaOrigen()).flatMap(cuenta -> {
            Instant ahora = reloj.instant();
            LocalDate hoy = LocalDate.now(reloj);
            Transferencia transferencia = Transferencia.recibida(id, cuenta.id(), comando.bancoDestino(),
                    Enmascarado.ultimos4(comando.cuentaDestino()), cifrador.cifrar(comando.cuentaDestino()),
                    cifrador.cifrar(comando.documentoDestino()), comando.monto(), comando.concepto(), hoy, ahora,
                    ahora.plus(parametros.arrendamientoRecibida()));

            Optional<MotivoRechazo> motivo = cuenta.validarDebito(comando.monto(), hoy);
            if (motivo.isPresent()) {
                transferencia.rechazar(motivo.get().name());
                return transferencias.insertar(transferencia).thenReturn(new Registro(transferencia, true));
            }
            ResultadoDebito debito = cuenta.aplicarDebito(id, transferencia.referenciaRpi(), comando.monto(),
                    hoy, ahora);
            transferencia.registrarGmf(debito.gmf());
            return cuentas.guardar(cuenta)
                    .then(transferencias.insertar(transferencia))
                    .then(movimientos.insertarTodos(debito.movimientos()))
                    .thenReturn(new Registro(transferencia, true));
        });
    }

    private Mono<Registro> recuperar(ComandoCrearTransferencia comando, String huella) {
        return idempotencia.buscar(comando.cuentaOrigen(), comando.idempotencyKey()).flatMap(previo -> {
            if (!previo.huella().equals(huella)) {
                return Mono.error(new IdempotencyKeyReutilizadaException());
            }
            return transferencias.buscarPorId(previo.transferenciaId()).map(t -> new Registro(t, false));
        });
    }

    /**
     * El envío a la RPI corre desacoplado de la petición HTTP: si el canal corta a los 3 s la llamada sigue
     * (cache + suscripción propia) y el resultado queda en BD. El canal espera solo hasta
     * esperaRespuestaCanal y, si no hay resultado, ve RECIBIDA.
     */
    private Mono<Transferencia> enviarYEsperar(Transferencia transferencia, ComandoCrearTransferencia comando) {
        SolicitudPagoRpi pago = new SolicitudPagoRpi(transferencia.referenciaRpi(), comando.bancoDestino(),
                comando.cuentaDestino(), comando.documentoDestino(), comando.monto(), transferencia.creadaEn());
        Mono<Transferencia> proceso = rpi.enviarPago(pago)
                .flatMap(resultado -> resolver(transferencia.id(), resultado))
                .cache();
        proceso.subscribe(
                t -> log.info("Transferencia {} resuelta: {}", t.id(), t.estado()),
                e -> log.error("No se pudo registrar el resultado de {}; el barrido la recuperará",
                        transferencia.id(), e));
        return proceso
                .timeout(parametros.esperaRespuestaCanal(), Mono.just(transferencia))
                .onErrorReturn(transferencia);
    }

    private Mono<Transferencia> resolver(UUID id, ResultadoRpi resultado) {
        return switch (resultado.estado()) {
            case ACEPTADO -> transiciones.aceptar(id, resultado.idRpi());
            case RECHAZADO -> reversar.rechazadaPorRpi(id, resultado.codigo());
            default -> transiciones.enVerificacion(id, reloj.instant().plus(parametros.primeraVerificacion()));
        };
    }
}
