package com.baf.transferencias.application.usecase;

import com.baf.transferencias.application.port.ResultadoRpi;
import com.baf.transferencias.application.port.RpiPort;
import com.baf.transferencias.domain.model.Transferencia;
import com.baf.transferencias.domain.repository.TransferenciaRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

import java.time.Clock;
import java.time.Instant;

/**
 * Barrido de pendientes (RECIBIDA vencidas y EN_VERIFICACION): consulta la RPI por referencia y resuelve.
 * Nunca reenvía el pago: la RPI decide. 404 solo reversa pasados 30 min desde fecha_hora del pago.
 */
@Service
public class VerificarTransferenciaPendienteUseCase {

    private static final Logger log = LoggerFactory.getLogger(VerificarTransferenciaPendienteUseCase.class);
    private static final int CONCURRENCIA = 5;

    private final TransferenciaRepository transferencias;
    private final RpiPort rpi;
    private final TransicionesTransferencia transiciones;
    private final ReversarTransferenciaUseCase reversar;
    private final ParametrosTransferencia parametros;
    private final Clock reloj;

    public VerificarTransferenciaPendienteUseCase(TransferenciaRepository transferencias, RpiPort rpi,
                                                  TransicionesTransferencia transiciones,
                                                  ReversarTransferenciaUseCase reversar,
                                                  ParametrosTransferencia parametros, Clock reloj) {
        this.transferencias = transferencias;
        this.rpi = rpi;
        this.transiciones = transiciones;
        this.reversar = reversar;
        this.parametros = parametros;
        this.reloj = reloj;
    }

    /** Procesa un lote y devuelve cuántas transferencias reclamó. */
    public Mono<Long> ejecutar() {
        Instant ahora = reloj.instant();
        return transferencias.reclamarPendientes(ahora, parametros.loteVerificacion(),
                        parametros.arrendamientoVerificacion())
                .flatMap(this::verificar, CONCURRENCIA)
                .count();
    }

    private Mono<Integer> verificar(Transferencia transferencia) {
        return rpi.consultar(transferencia.referenciaRpi())
                .flatMap(resultado -> resolver(transferencia, resultado))
                .doOnNext(t -> log.info("Verificación de {}: {}", t.id(), t.estado()))
                .onErrorResume(e -> {
                    log.warn("Verificación de {} falló; se reintentará: {}", transferencia.id(), e.toString());
                    return Mono.empty();
                })
                .then(Mono.just(1));
    }

    private Mono<Transferencia> resolver(Transferencia t, ResultadoRpi resultado) {
        return switch (resultado.estado()) {
            case ACEPTADO -> transiciones.aceptar(t.id(), resultado.idRpi());
            case RECHAZADO -> reversar.rechazadaPorRpi(t.id(), resultado.codigo());
            case NO_ENCONTRADO -> t.ventanaSinRegistroVencida(reloj.instant(), parametros.ventanaSinRegistro())
                    ? reversar.porSinRegistroRpi(t.id())
                    : mantenerEnVerificacion(t);
            case EN_PROCESO, DESCONOCIDO -> mantenerEnVerificacion(t);
        };
    }

    private Mono<Transferencia> mantenerEnVerificacion(Transferencia t) {
        if (t.estado() == com.baf.transferencias.domain.model.EstadoTransferencia.EN_VERIFICACION) {
            return Mono.just(t);
        }
        return transiciones.enVerificacion(t.id(), reloj.instant().plus(parametros.arrendamientoVerificacion()));
    }
}
