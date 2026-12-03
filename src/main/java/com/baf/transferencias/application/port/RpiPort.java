package com.baf.transferencias.application.port;

import reactor.core.publisher.Mono;

/** Contrato con la RPI. Ninguna operación termina en error: las fallas se traducen a DESCONOCIDO. */
public interface RpiPort {

    Mono<ResultadoRpi> enviarPago(SolicitudPagoRpi solicitud);

    Mono<ResultadoRpi> consultar(String referencia);
}
