package com.baf.transferencias.domain.exception;

/** La misma Idempotency-Key llegó con un cuerpo distinto (422). */
public class IdempotencyKeyReutilizadaException extends RuntimeException {

    public IdempotencyKeyReutilizadaException() {
        super("La Idempotency-Key ya se usó con una solicitud diferente");
    }
}
