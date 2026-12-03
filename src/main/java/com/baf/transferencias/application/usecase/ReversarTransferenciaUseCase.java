package com.baf.transferencias.application.usecase;

import com.baf.transferencias.application.port.UnidadDeTrabajo;
import com.baf.transferencias.domain.model.Movimiento;
import com.baf.transferencias.domain.model.Transferencia;
import com.baf.transferencias.domain.repository.CuentaRepository;
import com.baf.transferencias.domain.repository.MovimientoRepository;
import com.baf.transferencias.domain.repository.TransferenciaRepository;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Cierra una transferencia devolviendo débito y GMF. Una sola transacción: estado + saldo + movimiento.
 * Es idempotente: si la transferencia ya no está pendiente no se vuelve a reversar (jamás doble devolución).
 */
@Service
public class ReversarTransferenciaUseCase {

    static final String CODIGO_SIN_REGISTRO = "RPI_SIN_REGISTRO";

    private final TransferenciaRepository transferencias;
    private final CuentaRepository cuentas;
    private final MovimientoRepository movimientos;
    private final UnidadDeTrabajo uow;
    private final Clock reloj;

    public ReversarTransferenciaUseCase(TransferenciaRepository transferencias, CuentaRepository cuentas,
                                        MovimientoRepository movimientos, UnidadDeTrabajo uow, Clock reloj) {
        this.transferencias = transferencias;
        this.cuentas = cuentas;
        this.movimientos = movimientos;
        this.uow = uow;
        this.reloj = reloj;
    }

    /** La RPI informó RECHAZADO: estado RECHAZADA + reverso del débito y del GMF. */
    public Mono<Transferencia> rechazadaPorRpi(UUID id, String codigoRpi) {
        String codigo = codigoRpi == null || codigoRpi.isBlank() ? "RPI_RECHAZADO" : codigoRpi;
        return reversar(id, t -> t.rechazar(codigo));
    }

    /** La RPI sigue sin conocer la referencia pasada la ventana de 30 minutos: estado REVERSADA. */
    public Mono<Transferencia> porSinRegistroRpi(UUID id) {
        return reversar(id, t -> t.reversar(CODIGO_SIN_REGISTRO));
    }

    private Mono<Transferencia> reversar(UUID id, Consumer<Transferencia> transicion) {
        return uow.ejecutar(transferencias.buscarPorIdParaActualizar(id).flatMap(t -> {
            if (!t.estaPendiente()) {
                return Mono.just(t);
            }
            transicion.accept(t);
            return cuentas.buscarPorIdParaActualizar(t.cuentaOrigen()).flatMap(cuenta -> {
                Movimiento reverso = cuenta.aplicarReverso(t.id(), t.referenciaRpi(), t.monto(), t.gmf(),
                        t.fechaContable(), LocalDate.now(reloj), reloj.instant());
                return cuentas.guardar(cuenta)
                        .then(transferencias.actualizar(t))
                        .then(movimientos.insertarTodos(List.of(reverso)))
                        .thenReturn(t);
            });
        }));
    }
}
