package com.baf.transferencias.infrastructure.entrypoint.rest;

import com.baf.transferencias.application.usecase.ComandoCrearTransferencia;
import com.baf.transferencias.application.usecase.ConsultarMovimientosUseCase;
import com.baf.transferencias.application.usecase.ConsultarTransferenciaUseCase;
import com.baf.transferencias.application.usecase.CrearTransferenciaUseCase;
import com.baf.transferencias.domain.exception.SolicitudInvalidaException;
import com.baf.transferencias.domain.valueobject.DocumentoCliente;
import com.baf.transferencias.infrastructure.entrypoint.rest.Dtos.CrearTransferenciaRequest;
import com.baf.transferencias.infrastructure.entrypoint.rest.Dtos.MovimientosResponse;
import com.baf.transferencias.infrastructure.entrypoint.rest.Dtos.TransferenciaResponse;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

import java.time.LocalDate;
import java.util.UUID;

@RestController
@RequestMapping("/v1")
class TransferenciasController {

    private final CrearTransferenciaUseCase crear;
    private final ConsultarTransferenciaUseCase consultar;
    private final ConsultarMovimientosUseCase movimientos;

    TransferenciasController(CrearTransferenciaUseCase crear, ConsultarTransferenciaUseCase consultar,
                             ConsultarMovimientosUseCase movimientos) {
        this.crear = crear;
        this.consultar = consultar;
        this.movimientos = movimientos;
    }

    /** 202: la transferencia fue aceptada para procesamiento; el estado final puede llegar después (GET). */
    @PostMapping("/transferencias")
    Mono<ResponseEntity<TransferenciaResponse>> crear(
            @AuthenticationPrincipal Jwt jwt,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestBody(required = false) CrearTransferenciaRequest cuerpo) {
        if (cuerpo == null) {
            return Mono.error(new SolicitudInvalidaException("cuerpo obligatorio"));
        }
        return Mono.fromSupplier(() -> new ComandoCrearTransferencia(documento(jwt), idempotencyKey,
                        cuerpo.cuentaOrigen(), cuerpo.bancoDestino(), cuerpo.cuentaDestino(),
                        cuerpo.documentoDestino(), cuerpo.monto(), cuerpo.concepto()))
                .flatMap(crear::ejecutar)
                .map(t -> ResponseEntity.status(HttpStatus.ACCEPTED).body(TransferenciaResponse.de(t)));
    }

    @GetMapping("/transferencias/{id}")
    Mono<TransferenciaResponse> obtener(@AuthenticationPrincipal Jwt jwt, @PathVariable String id) {
        UUID uuid;
        try {
            uuid = UUID.fromString(id);
        } catch (IllegalArgumentException e) {
            return Mono.error(new SolicitudInvalidaException("id inválido"));
        }
        return consultar.ejecutar(uuid, documento(jwt)).map(TransferenciaResponse::de);
    }

    @GetMapping("/cuentas/{cuentaId}/movimientos")
    Mono<MovimientosResponse> movimientos(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable String cuentaId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate desde,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate hasta,
            @RequestParam(required = false) String cursor,
            @RequestParam(required = false) Integer limite) {
        return Mono.fromSupplier(() -> Dtos.decodificar(cursor))
                .map(java.util.Optional::of)
                .defaultIfEmpty(java.util.Optional.empty())
                .flatMap(c -> movimientos.ejecutar(documento(jwt), cuentaId, desde, hasta, c.orElse(null), limite))
                .map(MovimientosResponse::de);
    }

    private static DocumentoCliente documento(Jwt jwt) {
        return new DocumentoCliente(jwt.getSubject());
    }
}
