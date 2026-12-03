package com.baf.transferencias.infrastructure.persistence;

import com.baf.transferencias.domain.model.Cuenta;
import com.baf.transferencias.domain.model.EstadoCuenta;
import com.baf.transferencias.domain.model.TipoCuenta;
import com.baf.transferencias.domain.repository.CuentaRepository;
import com.baf.transferencias.domain.valueobject.DocumentoCliente;
import io.r2dbc.spi.Row;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Mono;

import java.time.LocalDate;
import java.time.YearMonth;

@Repository
class CuentaR2dbcRepository implements CuentaRepository {

    private static final String COLUMNAS = """
            id, titular_documento, tipo, estado, saldo_disponible, exenta_gmf, acumulado_exento_mes,
            mes_acumulado, tope_diario, acumulado_dia, dia_acumulado""";

    private final DatabaseClient db;

    CuentaR2dbcRepository(@Qualifier("escrituraClient") DatabaseClient db) {
        this.db = db;
    }

    @Override
    public Mono<Cuenta> buscarPorId(String id) {
        return consultar("SELECT " + COLUMNAS + " FROM cuentas WHERE id = :id", id);
    }

    @Override
    public Mono<Cuenta> buscarPorIdParaActualizar(String id) {
        return consultar("SELECT " + COLUMNAS + " FROM cuentas WHERE id = :id FOR UPDATE", id);
    }

    @Override
    public Mono<Void> guardar(Cuenta c) {
        return db.sql("""
                        UPDATE cuentas SET saldo_disponible = :saldo, acumulado_exento_mes = :exento,
                            mes_acumulado = :mes, acumulado_dia = :dia, dia_acumulado = :fecha
                        WHERE id = :id""")
                .bind("saldo", c.saldoDisponible())
                .bind("exento", c.acumuladoExentoMes())
                .bind("mes", c.mesAcumulado().toString())
                .bind("dia", c.acumuladoDia())
                .bind("fecha", c.diaAcumulado())
                .bind("id", c.id())
                .fetch().rowsUpdated().then();
    }

    private Mono<Cuenta> consultar(String sql, String id) {
        return db.sql(sql).bind("id", id).map((row, meta) -> mapear(row)).one();
    }

    private static Cuenta mapear(Row row) {
        return new Cuenta(
                Sql.texto(row, "id"),
                new DocumentoCliente(Sql.texto(row, "titular_documento")),
                TipoCuenta.valueOf(Sql.texto(row, "tipo")),
                EstadoCuenta.valueOf(Sql.texto(row, "estado")),
                Sql.decimal(row, "saldo_disponible"),
                Boolean.TRUE.equals(row.get("exenta_gmf", Boolean.class)),
                Sql.decimal(row, "acumulado_exento_mes"),
                YearMonth.parse(Sql.texto(row, "mes_acumulado")),
                Sql.decimal(row, "tope_diario"),
                Sql.decimal(row, "acumulado_dia"),
                row.get("dia_acumulado", LocalDate.class));
    }
}
