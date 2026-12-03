package com.baf.transferencias.application.port;

import reactor.core.publisher.Mono;

/** Frontera transaccional. Todo lo que se ejecute dentro confirma o revierte junto. */
public interface UnidadDeTrabajo {

    <T> Mono<T> ejecutar(Mono<T> operacion);
}
