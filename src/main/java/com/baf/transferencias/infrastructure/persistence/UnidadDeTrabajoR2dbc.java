package com.baf.transferencias.infrastructure.persistence;

import com.baf.transferencias.application.port.UnidadDeTrabajo;
import org.springframework.stereotype.Component;
import org.springframework.transaction.reactive.TransactionalOperator;
import reactor.core.publisher.Mono;

@Component
class UnidadDeTrabajoR2dbc implements UnidadDeTrabajo {

    private final TransactionalOperator operador;

    UnidadDeTrabajoR2dbc(TransactionalOperator operador) {
        this.operador = operador;
    }

    @Override
    public <T> Mono<T> ejecutar(Mono<T> operacion) {
        return operador.transactional(operacion);
    }
}
