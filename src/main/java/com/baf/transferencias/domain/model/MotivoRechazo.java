package com.baf.transferencias.domain.model;

/** Motivos de rechazo por reglas de la cuenta (se guardan como codigo_motivo). */
public enum MotivoRechazo {
    CUENTA_BLOQUEADA,
    TOPE_DIARIO_EXCEDIDO,
    SALDO_INSUFICIENTE
}
