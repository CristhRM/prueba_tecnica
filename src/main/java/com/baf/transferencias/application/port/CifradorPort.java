package com.baf.transferencias.application.port;

public interface CifradorPort {

    String cifrar(String textoPlano);

    /** Huella determinista no reversible (HMAC) para comparar solicitudes sin guardar datos sensibles. */
    String huella(String texto);
}
