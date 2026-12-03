package com.baf.transferencias.infrastructure.rpi;

import com.baf.transferencias.application.port.ResultadoRpi;
import com.baf.transferencias.application.port.RpiPort;
import com.baf.transferencias.application.port.SolicitudPagoRpi;
import com.baf.transferencias.domain.valueobject.Enmascarado;
import com.baf.transferencias.infrastructure.config.RpiProperties;
import com.baf.transferencias.infrastructure.rpi.RpiDtos.Conflicto;
import com.baf.transferencias.infrastructure.rpi.RpiDtos.PagoRequest;
import com.baf.transferencias.infrastructure.rpi.RpiDtos.PagoResponse;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.reactor.circuitbreaker.operator.CircuitBreakerOperator;
import io.github.resilience4j.reactor.retry.RetryOperator;
import io.github.resilience4j.retry.Retry;
import io.github.resilience4j.retry.RetryConfig;
import io.netty.channel.ChannelOption;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.client.reactive.ReactorClientHttpConnector;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;
import reactor.netty.http.client.HttpClient;

import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Base64;
import java.nio.charset.StandardCharsets;

/**
 * Adaptador de la RPI. Orden de resiliencia: Retry( CircuitBreaker( timeout( llamada ) ) ).
 * - Timeout del pago 12 s (> p99 = 9 s): evita falsos negativos; el canal no espera tanto (ver CrearTransferencia).
 * - Retry: una sola vez y solo ante 503 RPI-NR ("no recibió el pago"; reenviar es seguro). Nunca ante timeout,
 *   porque el pago pudo haberse procesado: ahí se consulta por referencia, no se reenvía.
 * - Circuito abierto: se responde DESCONOCIDO sin llamar; la transferencia queda EN_VERIFICACION.
 * - 409 RPI-DUP: se adopta resultado_original.
 */
@Component
public class RpiHttpClient implements RpiPort {

    private static final Logger log = LoggerFactory.getLogger(RpiHttpClient.class);
    private static final String BANCO_ORIGEN = "0099";
    private static final ZoneId BOGOTA = ZoneId.of("America/Bogota");

    /** Falla transitoria de la RPI que sí cuenta para el circuito. */
    static class RpiNoRecibioException extends RuntimeException {
        RpiNoRecibioException() {
            super("RPI-NR: la RPI no recibió el pago", null, false, false);
        }
    }

    static class RpiErrorException extends RuntimeException {
        RpiErrorException(String mensaje) {
            super(mensaje, null, false, false);
        }
    }

    private final WebClient web;
    private final RpiProperties props;
    private final CircuitBreaker circuito;
    private final Retry reintento;

    public RpiHttpClient(WebClient.Builder builder, RpiProperties props) {
        this.props = props;
        HttpClient http = HttpClient.create()
                .option(ChannelOption.CONNECT_TIMEOUT_MILLIS, (int) props.connectTimeout().toMillis());
        String credenciales = Base64.getEncoder()
                .encodeToString((props.usuario() + ":" + props.clave()).getBytes(StandardCharsets.UTF_8));
        this.web = builder.clone()
                .baseUrl(props.baseUrl())
                .clientConnector(new ReactorClientHttpConnector(http))
                .defaultHeader(HttpHeaders.AUTHORIZATION, "Basic " + credenciales)
                .build();
        this.circuito = CircuitBreaker.of("rpi", CircuitBreakerConfig.custom()
                .slidingWindowSize(props.ventanaCircuito())
                .minimumNumberOfCalls(props.minimoLlamadasCircuito())
                .failureRateThreshold(props.umbralFallosCircuito())
                .waitDurationInOpenState(props.esperaCircuitoAbierto())
                .permittedNumberOfCallsInHalfOpenState(3)
                .build());
        this.reintento = Retry.of("rpi", RetryConfig.custom()
                .maxAttempts(props.maxIntentos())
                .waitDuration(props.esperaReintento())
                .retryExceptions(RpiNoRecibioException.class)
                .build());
    }

    @Override
    public Mono<ResultadoRpi> enviarPago(SolicitudPagoRpi s) {
        PagoRequest cuerpo = new PagoRequest(s.referencia(), BANCO_ORIGEN, s.bancoDestino(), s.cuentaDestino(),
                s.documentoDestino(), s.monto(),
                DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(s.fechaHora().atZone(BOGOTA)));
        return Mono.defer(() -> web.post().uri("/rpi/v2/pagos").bodyValue(cuerpo)
                        .exchangeToMono(this::interpretarPago)
                        .timeout(props.timeoutPago()))
                .transformDeferred(CircuitBreakerOperator.of(circuito))
                .transformDeferred(RetryOperator.of(reintento))
                .onErrorResume(e -> aDesconocido("pago", s.referencia(), e));
    }

    @Override
    public Mono<ResultadoRpi> consultar(String referencia) {
        return Mono.defer(() -> web.get().uri("/rpi/v2/pagos/{ref}", referencia)
                        .exchangeToMono(this::interpretarConsulta)
                        .timeout(props.timeoutConsulta()))
                .transformDeferred(CircuitBreakerOperator.of(circuito))
                .onErrorResume(e -> aDesconocido("consulta", referencia, e));
    }

    private Mono<ResultadoRpi> interpretarPago(ClientResponse r) {
        HttpStatusCode status = r.statusCode();
        if (status.value() == 200) {
            return r.bodyToMono(PagoResponse.class).map(RpiHttpClient::aResultado);
        }
        if (status.value() == 409) {
            return r.bodyToMono(Conflicto.class)
                    .filter(c -> c.resultadoOriginal() != null)
                    .map(c -> aResultado(c.resultadoOriginal()))
                    .switchIfEmpty(Mono.just(ResultadoRpi.desconocido()));
        }
        return r.releaseBody().then(Mono.error(errorPara(status)));
    }

    private Mono<ResultadoRpi> interpretarConsulta(ClientResponse r) {
        int status = r.statusCode().value();
        if (status == 200) {
            return r.bodyToMono(PagoResponse.class).map(RpiHttpClient::aResultado);
        }
        if (status == 404) {
            return r.releaseBody().thenReturn(new ResultadoRpi(ResultadoRpi.Estado.NO_ENCONTRADO, null, null));
        }
        return r.releaseBody().then(Mono.error(errorPara(r.statusCode())));
    }

    private static RuntimeException errorPara(HttpStatusCode status) {
        if (status.value() == 503) {
            return new RpiNoRecibioException();
        }
        if (status.value() == 401) {
            log.error("RPI rechazó las credenciales del servicio (401): revisar RPI_USUARIO / RPI_CLAVE");
        }
        return new RpiErrorException("RPI respondió " + status.value());
    }

    private static ResultadoRpi aResultado(PagoResponse r) {
        ResultadoRpi.Estado estado = switch (r.estado() == null ? "" : r.estado()) {
            case "ACEPTADO" -> ResultadoRpi.Estado.ACEPTADO;
            case "RECHAZADO" -> ResultadoRpi.Estado.RECHAZADO;
            case "EN_PROCESO" -> ResultadoRpi.Estado.EN_PROCESO;
            default -> ResultadoRpi.Estado.DESCONOCIDO;
        };
        return new ResultadoRpi(estado, r.codigo(), r.idRpi());
    }

    private Mono<ResultadoRpi> aDesconocido(String operacion, String referencia, Throwable e) {
        String ref = Enmascarado.ultimos4(referencia);
        if (e instanceof CallNotPermittedException) {
            log.warn("RPI {} {}: circuito abierto, queda para verificación", operacion, ref);
        } else {
            log.warn("RPI {} {}: sin resultado ({}), queda para verificación", operacion, ref,
                    e.getClass().getSimpleName());
        }
        return Mono.just(ResultadoRpi.desconocido());
    }
}
