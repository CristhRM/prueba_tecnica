package com.baf.transferencias.domain.model;

import java.math.BigDecimal;
import java.util.List;

/** Afectación de saldo producida por un débito: el GMF calculado y los movimientos a registrar. */
public record ResultadoDebito(BigDecimal gmf, List<Movimiento> movimientos) {
}
