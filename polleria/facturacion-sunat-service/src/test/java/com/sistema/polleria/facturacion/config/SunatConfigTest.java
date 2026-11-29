package com.sistema.polleria.facturacion.config;

import com.sistema.polleria.facturacion.entity.EstadoSunat;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SunatConfigTest {

    @Test
    void validaDigitoVerificadorDelRuc() {
        assertTrue(SunatConfig.rucValido("20000000001"));   // RUC estándar de pruebas SUNAT beta
        assertTrue(SunatConfig.rucValido("20100070970"));   // otro RUC con dígito verificador correcto (0)
        assertFalse(SunatConfig.rucValido("20608945123"));  // dígito verificador incorrecto (debería ser 2)
        assertFalse(SunatConfig.rucValido("2000000000"));   // 10 dígitos
        assertFalse(SunatConfig.rucValido("30000000001"));  // prefijo inexistente
        assertFalse(SunatConfig.rucValido(null));
    }

    @Test
    void emisorConRucInvalidoNoArranca() {
        SunatConfig config = new SunatConfig();
        IllegalStateException ex = assertThrows(IllegalStateException.class, () -> config.emisorEntorno(
                "20608945123", "X", "X", "X", "110101", "ICA", "ICA", "ICA"));
        assertTrue(ex.getMessage().contains("20000000001"));
    }

    @Test
    void registradoBloqueaReenvioPeroNoPermiteTicket() {
        assertTrue(EstadoSunat.REGISTRADO.bloqueaReenvio());
        assertFalse(EstadoSunat.REGISTRADO.esDefinitivo());
        assertFalse(EstadoSunat.RECHAZADO.bloqueaReenvio());
        assertFalse(EstadoSunat.ERROR.bloqueaReenvio());
        assertTrue(EstadoSunat.ACEPTADO.bloqueaReenvio());
        assertTrue(EstadoSunat.REGISTRADO.name().length() <= 15); // cabe en la columna estado(15)
    }
}
