package com.baf.transferencias.domain.repository;

import com.baf.transferencias.domain.model.Cuenta;
import reactor.core.publisher.Mono;

public interface CuentaRepository {

    Mono<Cuenta> buscarPorId(String id);

    /** SELECT … FOR UPDATE: solo válido dentro de una unidad de trabajo. Serializa los débitos de la cuenta. */
    Mono<Cuenta> buscarPorIdParaActualizar(String id);

    Mono<Void> guardar(Cuenta cuenta);
}
