package com.sistema.polleria.feedback.service;

import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ProveedorLibroServiceTest {

    @Test
    void usaElEmisorDeFacturacionYLoCachea() {
        AtomicInteger llamadas = new AtomicInteger();
        ProveedorLibroService s = new ProveedorLibroService("http://localhost:1", "RESPALDO S.A.C.", "20000000001") {
            @Override
            protected Proveedor consultar() {
                llamadas.incrementAndGet();
                return new Proveedor("EMPRESA WEB S.A.C.", "20100070970");
            }
        };

        assertEquals(new ProveedorLibroService.Proveedor("EMPRESA WEB S.A.C.", "20100070970"), s.actual());
        s.actual();
        assertEquals(1, llamadas.get(), "se cachea 5 minutos");
    }

    @Test
    void siFacturacionNoRespondeUsaElRespaldoOLoUltimoConocido() {
        AtomicReference<ProveedorLibroService.Proveedor> respuesta = new AtomicReference<>(null);
        ProveedorLibroService s = new ProveedorLibroService("http://localhost:1", "RESPALDO S.A.C.", "20000000001") {
            @Override
            protected Proveedor consultar() {
                return respuesta.get();
            }
        };

        assertEquals(new ProveedorLibroService.Proveedor("RESPALDO S.A.C.", "20000000001"), s.actual());
    }

    @Test
    void conUnServicioInexistenteNoRevientaYDevuelveElRespaldo() {
        ProveedorLibroService s = new ProveedorLibroService("http://127.0.0.1:1", "RESPALDO S.A.C.", "20000000001");
        assertEquals("20000000001", s.actual().ruc());
    }
}
