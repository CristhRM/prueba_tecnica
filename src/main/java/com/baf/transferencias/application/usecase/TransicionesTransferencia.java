package com.baf.transferencias.application.usecase;

import com.baf.transferencias.application.port.UnidadDeTrabajo;
import com.baf.transferencias.domain.model.Transferencia;
import com.baf.transferencias.domain.repository.TransferenciaRepository;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

import java.time.Instant;
import java.util.UUID;

/**
 * Transiciones que no tocan el saldo (aceptar, pasar a verificación). Bloquea la fila y es idempotente:
 * si otra instancia ya resolvió la transferencia, devuelve el estado final sin cambiarlo.
 */
@Component
class TransicionesTransferencia {

    private final TransferenciaRepository transferencias;
    private final UnidadDeTrabajo uow;

    TransicionesTransferencia(TransferenciaRepository transferencias, UnidadDeTrabajo uow) {
        this.transferencias = transferencias;
        this.uow = uow;
    }

    Mono<Transferencia> aceptar(UUID id, String idRpi) {
        return aplicar(id, t -> t.aceptar(idRpi));
    }

    Mono<Transferencia> enVerificacion(UUID id, Instant proximaVerificacion) {
        return aplicar(id, t -> t.enVerificacion(proximaVerificacion));
    }

    private Mono<Transferencia> aplicar(UUID id, java.util.function.Consumer<Transferencia> transicion) {
        return uow.ejecutar(transferencias.buscarPorIdParaActualizar(id).flatMap(t -> {
            if (!t.estaPendiente()) {
                return Mono.just(t);
            }
            transicion.accept(t);
            return transferencias.actualizar(t).thenReturn(t);
        }));
    }
}
