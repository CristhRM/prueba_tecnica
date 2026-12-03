package com.baf.transferencias.domain.repository;

import com.baf.transferencias.domain.model.Transferencia;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

public interface TransferenciaRepository {

    Mono<Transferencia> buscarPorId(UUID id);

    Mono<Transferencia> buscarPorIdParaActualizar(UUID id);

    Mono<Void> insertar(Transferencia transferencia);

    Mono<Void> actualizar(Transferencia transferencia);

    /**
     * Reserva (con arrendamiento) hasta {@code limite} transferencias pendientes cuya verificación venció.
     * Es seguro con varias instancias: SKIP LOCKED evita que dos tomen la misma.
     */
    Flux<Transferencia> reclamarPendientes(Instant ahora, int limite, Duration arrendamiento);
}
