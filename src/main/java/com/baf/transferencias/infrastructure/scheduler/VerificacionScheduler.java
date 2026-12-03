package com.baf.transferencias.infrastructure.scheduler;

import com.baf.transferencias.application.usecase.VerificarTransferenciaPendienteUseCase;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Dispara el barrido de transferencias pendientes. fixedDelay evita solapar ejecuciones en una misma instancia;
 * entre instancias, la reclamación con SKIP LOCKED evita que dos procesen la misma transferencia.
 */
@Component
@ConditionalOnProperty(name = "baf.transferencias.barrido-habilitado", havingValue = "true", matchIfMissing = true)
class VerificacionScheduler {

    private static final Logger log = LoggerFactory.getLogger(VerificacionScheduler.class);

    private final VerificarTransferenciaPendienteUseCase verificar;

    VerificacionScheduler(VerificarTransferenciaPendienteUseCase verificar) {
        this.verificar = verificar;
    }

    @Scheduled(fixedDelayString = "${baf.transferencias.intervalo-barrido:10s}",
            initialDelayString = "${baf.transferencias.intervalo-barrido:10s}")
    void barrer() {
        try {
            Long procesadas = verificar.ejecutar().block();
            if (procesadas != null && procesadas > 0) {
                log.info("Barrido de verificación: {} transferencias procesadas", procesadas);
            }
        } catch (RuntimeException e) {
            log.error("Falló el barrido de verificación; se reintenta en el próximo ciclo", e);
        }
    }
}
