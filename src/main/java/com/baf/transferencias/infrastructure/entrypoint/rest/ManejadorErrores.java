package com.baf.transferencias.infrastructure.entrypoint.rest;

import com.baf.transferencias.domain.exception.AccesoDenegadoException;
import com.baf.transferencias.domain.exception.IdempotencyKeyReutilizadaException;
import com.baf.transferencias.domain.exception.LecturaNoDisponibleException;
import com.baf.transferencias.domain.exception.RecursoNoEncontradoException;
import com.baf.transferencias.domain.exception.SolicitudInvalidaException;
import com.baf.transferencias.infrastructure.entrypoint.rest.Dtos.ErrorResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.server.ServerWebInputException;

/** Traduce excepciones a HTTP. Los mensajes nunca incluyen datos sensibles. */
@RestControllerAdvice
class ManejadorErrores {

    private static final Logger log = LoggerFactory.getLogger(ManejadorErrores.class);

    @ExceptionHandler({SolicitudInvalidaException.class, IllegalArgumentException.class, ServerWebInputException.class})
    ResponseEntity<ErrorResponse> solicitudInvalida(Exception e) {
        String mensaje = e instanceof ServerWebInputException ? "Solicitud mal formada" : e.getMessage();
        return respuesta(HttpStatus.BAD_REQUEST, "SOLICITUD_INVALIDA", mensaje);
    }

    @ExceptionHandler(AccesoDenegadoException.class)
    ResponseEntity<ErrorResponse> accesoDenegado(AccesoDenegadoException e) {
        return respuesta(HttpStatus.FORBIDDEN, "ACCESO_DENEGADO", "No es titular del recurso");
    }

    @ExceptionHandler(RecursoNoEncontradoException.class)
    ResponseEntity<ErrorResponse> noEncontrado(RecursoNoEncontradoException e) {
        return respuesta(HttpStatus.NOT_FOUND, "NO_ENCONTRADO", "Recurso no encontrado");
    }

    @ExceptionHandler(IdempotencyKeyReutilizadaException.class)
    ResponseEntity<ErrorResponse> llaveReutilizada(IdempotencyKeyReutilizadaException e) {
        return respuesta(HttpStatus.UNPROCESSABLE_ENTITY, "IDEMPOTENCY_KEY_REUTILIZADA",
                "La llave ya se usó con una solicitud distinta");
    }

    @ExceptionHandler(LecturaNoDisponibleException.class)
    ResponseEntity<ErrorResponse> lecturaNoDisponible(LecturaNoDisponibleException e) {
        Throwable causa = e.getCause() == null ? e : e.getCause();
        log.warn("Lectura no disponible: {}: {}", causa.getClass().getSimpleName(), causa.getMessage());
        return noDisponible("CONSULTA_NO_DISPONIBLE");
    }

    @ExceptionHandler({DataAccessResourceFailureException.class, TransientDataAccessException.class})
    ResponseEntity<ErrorResponse> bdNoDisponible(Exception e) {
        log.error("Base de datos no disponible: {}", e.getClass().getSimpleName());
        return noDisponible("SERVICIO_NO_DISPONIBLE");
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<ErrorResponse> inesperado(Exception e) {
        log.error("Error inesperado", e);
        return respuesta(HttpStatus.INTERNAL_SERVER_ERROR, "ERROR_INTERNO", "Error interno");
    }

    private static ResponseEntity<ErrorResponse> noDisponible(String codigo) {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).header("Retry-After", "2")
                .body(new ErrorResponse(codigo, "Servicio temporalmente no disponible, reintente"));
    }

    private static ResponseEntity<ErrorResponse> respuesta(HttpStatus status, String codigo, String mensaje) {
        return ResponseEntity.status(status).body(new ErrorResponse(codigo, mensaje));
    }
}
