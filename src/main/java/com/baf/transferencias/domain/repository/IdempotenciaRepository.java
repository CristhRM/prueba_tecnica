package com.baf.transferencias.domain.repository;

import reactor.core.publisher.Mono;

import java.util.UUID;

public interface IdempotenciaRepository {

    record Registro(String huella, UUID transferenciaId) {
    }

    /**
     * Inserta la llave dentro de la transacción del débito. Devuelve false si ya existía; si otra
     * transacción la está insertando, espera a que confirme (la restricción única es el árbitro).
     */
    Mono<Boolean> registrar(String cuentaOrigen, String llave, String huella, UUID transferenciaId);

    Mono<Registro> buscar(String cuentaOrigen, String llave);
}
