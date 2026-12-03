package com.baf.transferencias.domain.repository;

import com.baf.transferencias.domain.model.Movimiento;
import reactor.core.publisher.Mono;

import java.time.LocalDate;
import java.util.List;

public interface MovimientoRepository {

    /** Posición a partir de la cual continúa el extracto (keyset): el último movimiento ya entregado. */
    record Cursor(LocalDate fechaContable, long id) {
    }

    Mono<Void> insertarTodos(List<Movimiento> movimientos);

    /**
     * Del más reciente al más antiguo (fecha_contable DESC, id DESC). {@code despuesDe} nulo = primera página.
     * Devuelve como máximo {@code limite} filas; el coste no depende de la profundidad de la página.
     */
    Mono<List<Movimiento>> buscarPagina(String cuentaId, LocalDate desde, LocalDate hasta,
                                        Cursor despuesDe, int limite);
}
