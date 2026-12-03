package com.baf.transferencias.domain.valueobject;

public final class Enmascarado {

    private Enmascarado() {
    }

    /** Devuelve XXXX + los 4 últimos caracteres. Es la única forma de mostrar documentos y cuentas. */
    public static String ultimos4(String valor) {
        if (valor == null || valor.isBlank()) {
            return "XXXX";
        }
        String limpio = valor.trim();
        String cola = limpio.length() <= 4 ? limpio : limpio.substring(limpio.length() - 4);
        return "XXXX" + cola;
    }
}
