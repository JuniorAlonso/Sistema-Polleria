package com.sistema.polleria.facturacion.config;

import com.sistema.polleria.facturacion.service.ConfiguracionNoDisponibleException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.AEADBadTagException;
import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;

/**
 * Cifra los secretos que se cargan desde la web (certificado .p12, su contraseña y la clave SOL)
 * con AES-256-GCM antes de guardarlos en PostgreSQL.
 *
 * <p>La clave maestra NO está en la base: sale de {@code SUNAT_CLAVE_CIFRADO} (.env o Secret Manager).
 * Si alguien copia la base, sin esa variable los datos son inútiles. GCM además detecta cualquier
 * alteración del dato cifrado. El "contexto" (nombre del campo) va como AAD para que un valor cifrado
 * no pueda copiarse de un campo a otro.
 *
 * <p>Formato: [versión=1][IV 12 bytes][texto cifrado + tag 16 bytes].
 */
@Component
public class CifradorSecretos {

    static final int LONGITUD_MINIMA = 32;
    private static final byte VERSION = 1;
    private static final int IV_BYTES = 12;
    private static final int TAG_BITS = 128;

    private final SecretKey clave;
    private final SecureRandom aleatorio = new SecureRandom();

    public CifradorSecretos(@Value("${sunat.clave-cifrado:}") String secreto) {
        if (secreto == null || secreto.isBlank()) {
            this.clave = null;
            return;
        }
        if (secreto.length() < LONGITUD_MINIMA) {
            throw new IllegalStateException("SUNAT_CLAVE_CIFRADO debe tener al menos " + LONGITUD_MINIMA
                    + " caracteres aleatorios (genera una con un generador de contraseñas).");
        }
        try {
            byte[] bytes = MessageDigest.getInstance("SHA-256").digest(secreto.getBytes(StandardCharsets.UTF_8));
            this.clave = new SecretKeySpec(bytes, "AES");
        } catch (Exception e) {
            throw new IllegalStateException("No se pudo preparar la clave de cifrado", e);
        }
    }

    public boolean disponible() {
        return clave != null;
    }

    public byte[] cifrar(byte[] plano, String contexto) {
        exigirClave();
        try {
            byte[] iv = new byte[IV_BYTES];
            aleatorio.nextBytes(iv);
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.ENCRYPT_MODE, clave, new GCMParameterSpec(TAG_BITS, iv));
            c.updateAAD(contexto.getBytes(StandardCharsets.UTF_8));
            byte[] cifrado = c.doFinal(plano);
            return ByteBuffer.allocate(1 + IV_BYTES + cifrado.length).put(VERSION).put(iv).put(cifrado).array();
        } catch (Exception e) {
            throw new IllegalStateException("No se pudo cifrar el secreto", e);
        }
    }

    public byte[] descifrar(byte[] dato, String contexto) {
        exigirClave();
        if (dato == null || dato.length < 1 + IV_BYTES + TAG_BITS / 8 || dato[0] != VERSION) {
            throw new IllegalStateException("Secreto cifrado con formato inválido (" + contexto + ")");
        }
        try {
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.DECRYPT_MODE, clave, new GCMParameterSpec(TAG_BITS, dato, 1, IV_BYTES));
            c.updateAAD(contexto.getBytes(StandardCharsets.UTF_8));
            return c.doFinal(dato, 1 + IV_BYTES, dato.length - 1 - IV_BYTES);
        } catch (AEADBadTagException e) {
            throw new IllegalStateException("No se pudo descifrar " + contexto
                    + ": SUNAT_CLAVE_CIFRADO cambió o el dato fue alterado. Vuelve a cargarlo desde la web.");
        } catch (Exception e) {
            throw new IllegalStateException("No se pudo descifrar " + contexto, e);
        }
    }

    private void exigirClave() {
        if (clave == null) {
            throw new ConfiguracionNoDisponibleException("El servidor no tiene SUNAT_CLAVE_CIFRADO configurada:"
                    + " no se pueden guardar ni leer certificados o claves SOL cargados desde la web.");
        }
    }
}
