package com.baf.transferencias.infrastructure.persistence;

import com.baf.transferencias.domain.model.EstadoTransferencia;
import com.baf.transferencias.domain.model.Transferencia;
import com.baf.transferencias.domain.repository.TransferenciaRepository;
import io.r2dbc.spi.Row;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

@Repository
class TransferenciaR2dbcRepository implements TransferenciaRepository {

    private static final String COLUMNAS = """
            id, cuenta_origen, banco_destino, cuenta_destino_mascara, cuenta_destino_cifrada,
            documento_destino_cifrado, monto, gmf, concepto, estado, codigo_motivo, referencia_rpi, id_rpi,
            fecha_contable, creada_en, verificar_despues_de""";

    private final DatabaseClient db;

    TransferenciaR2dbcRepository(@Qualifier("escrituraClient") DatabaseClient db) {
        this.db = db;
    }

    @Override
    public Mono<Transferencia> buscarPorId(UUID id) {
        return db.sql("SELECT " + COLUMNAS + " FROM transferencias WHERE id = :id")
                .bind("id", id).map((row, meta) -> mapear(row)).one();
    }

    @Override
    public Mono<Transferencia> buscarPorIdParaActualizar(UUID id) {
        return db.sql("SELECT " + COLUMNAS + " FROM transferencias WHERE id = :id FOR UPDATE")
                .bind("id", id).map((row, meta) -> mapear(row)).one();
    }

    @Override
    public Mono<Void> insertar(Transferencia t) {
        var spec = db.sql("""
                INSERT INTO transferencias (id, cuenta_origen, banco_destino, cuenta_destino_mascara,
                    cuenta_destino_cifrada, documento_destino_cifrado, monto, gmf, concepto, estado, codigo_motivo,
                    referencia_rpi, id_rpi, fecha_contable, creada_en, verificar_despues_de)
                VALUES (:id, :cuenta, :banco, :mascara, :cuentaCifrada, :docCifrado, :monto, :gmf, :concepto,
                    :estado, :motivo, :referencia, :idRpi, :fecha, :creada, :verificar)""")
                .bind("id", t.id())
                .bind("cuenta", t.cuentaOrigen())
                .bind("banco", t.bancoDestino())
                .bind("mascara", t.cuentaDestinoMascara())
                .bind("cuentaCifrada", t.cuentaDestinoCifrada())
                .bind("docCifrado", t.documentoDestinoCifrado())
                .bind("monto", t.monto())
                .bind("gmf", t.gmf())
                .bind("estado", t.estado().name())
                .bind("referencia", t.referenciaRpi())
                .bind("fecha", t.fechaContable())
                .bind("creada", t.creadaEn());
        spec = Sql.bind(spec, "concepto", t.concepto(), String.class);
        spec = Sql.bind(spec, "motivo", t.codigoMotivo(), String.class);
        spec = Sql.bind(spec, "idRpi", t.idRpi(), String.class);
        spec = Sql.bind(spec, "verificar", t.verificarDespuesDe(), Instant.class);
        return spec.fetch().rowsUpdated().then();
    }

    @Override
    public Mono<Void> actualizar(Transferencia t) {
        var spec = db.sql("""
                        UPDATE transferencias SET estado = :estado, gmf = :gmf, codigo_motivo = :motivo,
                            id_rpi = :idRpi, verificar_despues_de = :verificar, actualizada_en = now()
                        WHERE id = :id""")
                .bind("estado", t.estado().name())
                .bind("gmf", t.gmf())
                .bind("id", t.id());
        spec = Sql.bind(spec, "motivo", t.codigoMotivo(), String.class);
        spec = Sql.bind(spec, "idRpi", t.idRpi(), String.class);
        spec = Sql.bind(spec, "verificar", t.verificarDespuesDe(), Instant.class);
        return spec.fetch().rowsUpdated().then();
    }

    @Override
    public Flux<Transferencia> reclamarPendientes(Instant ahora, int limite, Duration arrendamiento) {
        return db.sql("""
                        UPDATE transferencias SET verificar_despues_de = :nuevo
                        WHERE id IN (
                            SELECT id FROM transferencias
                            WHERE estado IN ('RECIBIDA', 'EN_VERIFICACION') AND verificar_despues_de <= :ahora
                            ORDER BY verificar_despues_de
                            LIMIT :limite
                            FOR UPDATE SKIP LOCKED)
                        RETURNING\s""" + COLUMNAS)
                .bind("nuevo", ahora.plus(arrendamiento))
                .bind("ahora", ahora)
                .bind("limite", limite)
                .map((row, meta) -> mapear(row))
                .all();
    }

    private static Transferencia mapear(Row row) {
        return new Transferencia(
                Sql.uuid(row, "id"),
                Sql.texto(row, "cuenta_origen"),
                Sql.texto(row, "banco_destino"),
                Sql.texto(row, "cuenta_destino_mascara"),
                Sql.texto(row, "cuenta_destino_cifrada"),
                Sql.texto(row, "documento_destino_cifrado"),
                Sql.decimal(row, "monto"),
                Sql.decimal(row, "gmf"),
                Sql.texto(row, "concepto"),
                EstadoTransferencia.valueOf(Sql.texto(row, "estado")),
                Sql.texto(row, "codigo_motivo"),
                Sql.texto(row, "referencia_rpi"),
                Sql.texto(row, "id_rpi"),
                row.get("fecha_contable", LocalDate.class),
                Sql.instante(row, "creada_en"),
                Sql.instante(row, "verificar_despues_de"));
    }
}
