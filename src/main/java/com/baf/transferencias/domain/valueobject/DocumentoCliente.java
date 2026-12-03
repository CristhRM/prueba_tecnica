package com.baf.transferencias.domain.valueobject;

import java.util.Objects;

/** Documento de un cliente ("CC 1094887321"). Normalizado para comparar con el claim sub del JWT. */
public record DocumentoCliente(String valor) {

    public DocumentoCliente {
        Objects.requireNonNull(valor, "documento requerido");
        valor = valor.trim().replaceAll("\\s+", " ").toUpperCase();
        if (valor.isEmpty()) {
            throw new IllegalArgumentException("documento vacío");
        }
    }

    public String enmascarado() {
        return Enmascarado.ultimos4(valor);
    }

    @Override
    public String toString() {
        return enmascarado();
    }
}
