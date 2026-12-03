package com.baf.transferencias.infrastructure.config;

import com.baf.transferencias.application.usecase.ParametrosTransferencia;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;
import java.time.ZoneId;

@Configuration(proxyBeanMethods = false)
class AplicacionConfig {

    /** La fecha contable y el tope diario se calculan en hora de Bogotá (UTC-5). */
    @Bean
    Clock reloj() {
        return Clock.system(ZoneId.of("America/Bogota"));
    }

    @Bean
    ParametrosTransferencia parametrosTransferencia(TransferenciasProperties propiedades) {
        return propiedades.parametros();
    }
}
