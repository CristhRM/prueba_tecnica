package com.baf.transferencias.domain.model;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * Impacto contable auditado e inmutable. El valor lleva signo: débitos negativos, reversos positivos.
 * El id lo asigna la base (identity) y es monótono por cuenta porque se inserta con la cuenta bloqueada.
 */
public record Movimiento(
        Long id,
        String cuentaId,
        UUID transferenciaId,
        TipoMovimiento tipo,
        LocalDate fechaContable,
        BigDecimal valor,
        BigDecimal saldoPosterior,
        String referencia,
        Instant creadoEn) {
}
