package com.baf.transferencias.application.usecase;

import com.baf.transferencias.domain.exception.AccesoDenegadoException;
import com.baf.transferencias.domain.exception.SolicitudInvalidaException;
import com.baf.transferencias.domain.model.Movimiento;
import com.baf.transferencias.domain.repository.CuentaRepository;
import com.baf.transferencias.domain.repository.MovimientoRepository;
import com.baf.transferencias.domain.repository.MovimientoRepository.Cursor;
import com.baf.transferencias.domain.valueobject.DocumentoCliente;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

import java.time.LocalDate;
import java.util.List;

@Service
public class ConsultarMovimientosUseCase {

    public static final int LIMITE_POR_DEFECTO = 50;
    public static final int LIMITE_MAXIMO = 200;

    /** siguiente es nulo cuando no hay más páginas. */
    public record Pagina(List<Movimiento> movimientos, Cursor siguiente) {
    }

    private final CuentaRepository cuentas;
    private final MovimientoRepository movimientos;

    public ConsultarMovimientosUseCase(CuentaRepository cuentas, MovimientoRepository movimientos) {
        this.cuentas = cuentas;
        this.movimientos = movimientos;
    }

    public Mono<Pagina> ejecutar(DocumentoCliente solicitante, String cuentaId, LocalDate desde, LocalDate hasta,
                                 Cursor despuesDe, Integer limite) {
        if (desde == null || hasta == null || desde.isAfter(hasta)) {
            return Mono.error(new SolicitudInvalidaException("desde y hasta son obligatorios y desde <= hasta"));
        }
        int tamano = limite == null ? LIMITE_POR_DEFECTO : limite;
        if (tamano < 1 || tamano > LIMITE_MAXIMO) {
            return Mono.error(new SolicitudInvalidaException("limite debe estar entre 1 y " + LIMITE_MAXIMO));
        }
        return cuentas.buscarPorId(cuentaId)
                .filter(cuenta -> cuenta.esTitular(solicitante))
                .switchIfEmpty(Mono.error(new AccesoDenegadoException()))
                .then(Mono.defer(() -> movimientos.buscarPagina(cuentaId, desde, hasta, despuesDe, tamano + 1)))
                .map(filas -> armarPagina(filas, tamano));
    }

    private Pagina armarPagina(List<Movimiento> filas, int tamano) {
        if (filas.size() <= tamano) {
            return new Pagina(filas, null);
        }
        List<Movimiento> pagina = filas.subList(0, tamano);
        Movimiento ultimo = pagina.get(tamano - 1);
        return new Pagina(pagina, new Cursor(ultimo.fechaContable(), ultimo.id()));
    }
}
