package com.baf.transferencias.infrastructure.persistence;

import com.baf.transferencias.domain.repository.IdempotenciaRepository;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Mono;

import java.util.UUID;

@Repository
class IdempotenciaR2dbcRepository implements IdempotenciaRepository {

    private final DatabaseClient db;

    IdempotenciaR2dbcRepository(@Qualifier("escrituraClient") DatabaseClient db) {
        this.db = db;
    }

    @Override
    public Mono<Boolean> registrar(String cuentaOrigen, String llave, String huella, UUID transferenciaId) {
        return db.sql("""
                        INSERT INTO idempotencia (cuenta_origen, idempotency_key, huella_solicitud, transferencia_id)
                        VALUES (:cuenta, :llave, :huella, :transferencia)
                        ON CONFLICT (cuenta_origen, idempotency_key) DO NOTHING""")
                .bind("cuenta", cuentaOrigen)
                .bind("llave", llave)
                .bind("huella", huella)
                .bind("transferencia", transferenciaId)
                .fetch().rowsUpdated()
                .map(filas -> filas > 0);
    }

    @Override
    public Mono<Registro> buscar(String cuentaOrigen, String llave) {
        return db.sql("""
                        SELECT huella_solicitud, transferencia_id FROM idempotencia
                        WHERE cuenta_origen = :cuenta AND idempotency_key = :llave""")
                .bind("cuenta", cuentaOrigen)
                .bind("llave", llave)
                .map((row, meta) -> new Registro(Sql.texto(row, "huella_solicitud"), Sql.uuid(row, "transferencia_id")))
                .one();
    }
}
