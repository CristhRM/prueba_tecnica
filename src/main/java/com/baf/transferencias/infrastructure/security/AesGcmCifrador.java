package com.baf.transferencias.infrastructure.security;

import com.baf.transferencias.application.port.CifradorPort;
import com.baf.transferencias.infrastructure.config.SeguridadProperties;
import org.springframework.stereotype.Component;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;

/** AES-256-GCM con IV aleatorio por valor (IV || cifrado en Base64). La clave llega en DATA_KEY (Base64, 32 bytes). */
@Component
class AesGcmCifrador implements CifradorPort {

    private static final int IV_BYTES = 12;
    private static final int TAG_BITS = 128;

    private final SecretKeySpec claveDatos;
    private final SecretKeySpec claveHuella;
    private final SecureRandom azar = new SecureRandom();

    AesGcmCifrador(SeguridadProperties props) {
        byte[] clave;
        try {
            clave = Base64.getDecoder().decode(props.dataKey() == null ? "" : props.dataKey());
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("DATA_KEY debe ser Base64 válido", e);
        }
        if (clave.length != 32) {
            throw new IllegalStateException("DATA_KEY debe decodificar a 32 bytes (AES-256)");
        }
        this.claveDatos = new SecretKeySpec(clave, "AES");
        this.claveHuella = new SecretKeySpec(hmac(clave, "huella-solicitud"), "HmacSHA256");
    }

    @Override
    public String cifrar(String textoPlano) {
        try {
            byte[] iv = new byte[IV_BYTES];
            azar.nextBytes(iv);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, claveDatos, new GCMParameterSpec(TAG_BITS, iv));
            byte[] cifrado = cipher.doFinal(textoPlano.getBytes(StandardCharsets.UTF_8));
            byte[] salida = new byte[iv.length + cifrado.length];
            System.arraycopy(iv, 0, salida, 0, iv.length);
            System.arraycopy(cifrado, 0, salida, iv.length, cifrado.length);
            return Base64.getEncoder().encodeToString(salida);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("No fue posible cifrar", e);
        }
    }

    @Override
    public String huella(String texto) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(claveHuella);
            return HexFormat.of().formatHex(mac.doFinal(texto.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("No fue posible calcular la huella", e);
        }
    }

    private static byte[] hmac(byte[] clave, String texto) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(clave, "HmacSHA256"));
            return mac.doFinal(texto.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
