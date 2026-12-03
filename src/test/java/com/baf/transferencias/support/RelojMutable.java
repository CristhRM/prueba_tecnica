package com.baf.transferencias.support;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;

/** Reloj controlable para probar ventanas de tiempo (30 min sin registro) sin esperar. */
public class RelojMutable extends Clock {

    private final ZoneId zona;
    private volatile Instant ahora;

    public RelojMutable(Instant inicial, ZoneId zona) {
        this.ahora = inicial;
        this.zona = zona;
    }

    public void fijar(Instant instante) {
        this.ahora = instante;
    }

    public void avanzar(Duration duracion) {
        this.ahora = ahora.plus(duracion);
    }

    @Override
    public ZoneId getZone() {
        return zona;
    }

    @Override
    public Clock withZone(ZoneId nuevaZona) {
        return new RelojMutable(ahora, nuevaZona);
    }

    @Override
    public Instant instant() {
        return ahora;
    }
}
