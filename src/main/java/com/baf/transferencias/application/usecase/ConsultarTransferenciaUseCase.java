package com.baf.transferencias.application.usecase;

import com.baf.transferencias.domain.exception.RecursoNoEncontradoException;
import com.baf.transferencias.domain.model.Transferencia;
import com.baf.transferencias.domain.repository.CuentaRepository;
import com.baf.transferencias.domain.repository.TransferenciaRepository;
import com.baf.transferencias.domain.valueobject.DocumentoCliente;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

import java.util.UUID;

@Service
public class ConsultarTransferenciaUseCase {

    private final TransferenciaRepository transferencias;
    private final CuentaRepository cuentas;

    public ConsultarTransferenciaUseCase(TransferenciaRepository transferencias, CuentaRepository cuentas) {
        this.transferencias = transferencias;
        this.cuentas = cuentas;
    }

    /** Transferencia ajena y transferencia inexistente se ven igual (404). */
    public Mono<Transferencia> ejecutar(UUID id, DocumentoCliente solicitante) {
        return transferencias.buscarPorId(id)
                .filterWhen(t -> cuentas.buscarPorId(t.cuentaOrigen())
                        .map(cuenta -> cuenta.esTitular(solicitante))
                        .defaultIfEmpty(false))
                .switchIfEmpty(Mono.error(new RecursoNoEncontradoException("Transferencia")));
    }
}
