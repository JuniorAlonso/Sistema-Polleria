package com.sistema.polleria.facturacion.config;

import com.sistema.polleria.facturacion.service.ConfiguracionNoDisponibleException;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;

class CifradorSecretosTest {

    private static final String CLAVE = "clave-maestra-de-pruebas-con-32-caracteres!!";

    @Test
    void cifraYDescifraSinDejarElTextoPlanoNiRepetirIv() {
        CifradorSecretos c = new CifradorSecretos(CLAVE);
        byte[] plano = "moddatos".getBytes(StandardCharsets.UTF_8);

        byte[] a = c.cifrar(plano, "campo");
        byte[] b = c.cifrar(plano, "campo");

        assertFalse(new String(a, StandardCharsets.ISO_8859_1).contains("moddatos"));
        assertFalse(java.util.Arrays.equals(a, b), "cada cifrado usa un IV aleatorio");
        assertArrayEquals(plano, c.descifrar(a, "campo"));
    }

    @Test
    void detectaAlteracionCampoEquivocadoYClaveDistinta() {
        CifradorSecretos c = new CifradorSecretos(CLAVE);
        byte[] cifrado = c.cifrar("secreto".getBytes(StandardCharsets.UTF_8), "sol");

        byte[] alterado = cifrado.clone();
        alterado[alterado.length - 1] ^= 1;
        assertThrows(IllegalStateException.class, () -> c.descifrar(alterado, "sol"));
        assertThrows(IllegalStateException.class, () -> c.descifrar(cifrado, "cert"));

        CifradorSecretos otraClave = new CifradorSecretos("otra-clave-maestra-distinta-de-32-caracteres");
        assertThrows(IllegalStateException.class, () -> otraClave.descifrar(cifrado, "sol"));
    }

    @Test
    void sinClaveNoCifraYConClaveCortaNoArranca() {
        CifradorSecretos sinClave = new CifradorSecretos("");
        assertFalse(sinClave.disponible());
        assertThrows(ConfiguracionNoDisponibleException.class, () -> sinClave.cifrar(new byte[]{1}, "x"));

        assertThrows(IllegalStateException.class, () -> new CifradorSecretos("corta"));
    }
}
