package com.baf.transferencias.infrastructure.persistence;

import com.baf.transferencias.domain.exception.LecturaNoDisponibleException;
import com.baf.transferencias.domain.model.Movimiento;
import com.baf.transferencias.domain.model.TipoMovimiento;
import com.baf.transferencias.domain.repository.MovimientoRepository;
import io.r2dbc.spi.Row;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.LocalDate;
import java.util.List;

@Repository
class MovimientoR2dbcRepository implements MovimientoRepository {

    private static final String PAGINA = """
            SELECT id, fecha_contable, tipo, valor, saldo_posterior, referencia
            FROM movimientos
            WHERE cuenta_id = :cuenta AND fecha_contable BETWEEN :desde AND :hasta""";

    private static final String ORDEN = " ORDER BY fecha_contable DESC, id DESC LIMIT :limite";

    // Comparación de fila (keyset): el índice (cuenta_id, fecha_contable DESC, id DESC) entrega las filas ya ordenadas.
    private static final String DESPUES_DE =
            " AND (fecha_contable, id) < (CAST(:cursorFecha AS date), CAST(:cursorId AS bigint))";

    private final DatabaseClient escritura;
    private final DatabaseClient lectura;

    MovimientoR2dbcRepository(@Qualifier("escrituraClient") DatabaseClient escritura,
                              @Qualifier("lecturaClient") DatabaseClient lectura) {
        this.escritura = escritura;
        this.lectura = lectura;
    }

    @Override
    public Mono<Void> insertarTodos(List<Movimiento> movimientos) {
        return Flux.fromIterable(movimientos)
                .concatMap(m -> escritura.sql("""
                                INSERT INTO movimientos (cuenta_id, transferencia_id, tipo, fecha_contable, valor,
                                    saldo_posterior, referencia, creado_en)
                                VALUES (:cuenta, :transferencia, :tipo, :fecha, :valor, :saldo, :referencia, :creado)""")
                        .bind("cuenta", m.cuentaId())
                        .bind("transferencia", m.transferenciaId())
                        .bind("tipo", m.tipo().name())
                        .bind("fecha", m.fechaContable())
                        .bind("valor", m.valor())
                        .bind("saldo", m.saldoPosterior())
                        .bind("referencia", m.referencia())
                        .bind("creado", m.creadoEn())
                        .fetch().rowsUpdated())
                .then();
    }

    @Override
    public Mono<List<Movimiento>> buscarPagina(String cuentaId, LocalDate desde, LocalDate hasta,
                                               Cursor despuesDe, int limite) {
        String sql = PAGINA + (despuesDe == null ? "" : DESPUES_DE) + ORDEN;
        var spec = lectura.sql(sql)
                .bind("cuenta", cuentaId)
                .bind("desde", desde)
                .bind("hasta", hasta)
                .bind("limite", limite);
        if (despuesDe != null) {
            spec = spec.bind("cursorFecha", despuesDe.fechaContable()).bind("cursorId", despuesDe.id());
        }
        return spec.map((row, meta) -> mapear(row, cuentaId)).all().collectList()
                .onErrorMap(LecturaNoDisponibleException::new);
    }

    private static Movimiento mapear(Row row, String cuentaId) {
        return new Movimiento(
                row.get("id", Long.class),
                cuentaId,
                null,
                TipoMovimiento.valueOf(Sql.texto(row, "tipo")),
                row.get("fecha_contable", LocalDate.class),
                Sql.decimal(row, "valor"),
                Sql.decimal(row, "saldo_posterior"),
                Sql.texto(row, "referencia"),
                null);
    }
}
