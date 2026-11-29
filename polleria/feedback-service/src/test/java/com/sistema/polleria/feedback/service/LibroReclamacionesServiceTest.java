package com.sistema.polleria.feedback.service;

import com.sistema.polleria.feedback.dto.CrearHojaRequest;
import com.sistema.polleria.feedback.dto.ResponderHojaRequest;
import com.sistema.polleria.feedback.entity.HojaReclamacion;
import com.sistema.polleria.feedback.repository.HojaReclamacionRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.LocalDateTime;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class LibroReclamacionesServiceTest {

    @Mock
    private HojaReclamacionRepository repo;

    @Mock
    private LibroCorreoService correoService;

    @InjectMocks
    private LibroReclamacionesService service;

    @BeforeEach
    void initSync() {
        TransactionSynchronizationManager.initSynchronization();
    }

    @AfterEach
    void clearSync() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    private CrearHojaRequest requestValido() {
        CrearHojaRequest req = new CrearHojaRequest();
        req.setTipo("RECLAMO");
        req.setNombreCompleto("María Pérez Quispe");
        req.setTipoDocumento("DNI");
        req.setNumeroDocumento("75342678");
        req.setDomicilio("Av. Los Maestros 450, Ica");
        req.setEmail("maria@example.com");
        req.setTelefono("987654321");
        req.setEsMenorDeEdad(false);
        req.setBienTipo("PRODUCTO");
        req.setBienDescripcion("1 Pollo a la brasa");
        req.setMontoReclamado(new BigDecimal("58.00"));
        req.setDetalle("El pedido llegó incompleto.");
        req.setPedidoConsumidor("Reposición del producto faltante.");
        req.setDeclaracionAceptada(true);
        return req;
    }

    @Test
    void registrarGuardaPrimeroYEnviaDespuesDelCommit() {
        when(repo.countByIpOrigenAndCreadoEnAfter(anyString(), any())).thenReturn(0L);
        when(repo.countByEmailAndCreadoEnAfter(anyString(), any())).thenReturn(0L);
        when(repo.saveAndFlush(any(HojaReclamacion.class))).thenAnswer(inv -> {
            HojaReclamacion h = inv.getArgument(0);
            h.setId(42L);
            return h;
        });
        when(repo.save(any(HojaReclamacion.class))).thenAnswer(inv -> inv.getArgument(0));

        HojaReclamacion res = service.registrar(requestValido(), "127.0.0.1");

        assertNotNull(res.getNumero());
        assertTrue(res.getNumero().matches("LR-\\d{4}-000042"));
        assertEquals("PENDIENTE", res.getEstado());
        verify(correoService, never()).enviarCopia(any());

        for (TransactionSynchronization sync : TransactionSynchronizationManager.getSynchronizations()) {
            sync.afterCommit();
        }
        verify(correoService, times(1)).enviarCopia(42L);
    }

    @Test
    void sumarDiasHabilesOmiteSabadoYDomingo() {
        LocalDateTime lunes = LocalDateTime.of(2026, 11, 23, 10, 0); // Lunes
        LocalDateTime vence = LibroReclamacionesService.sumarDiasHabiles(lunes, 15);
        // 15 días hábiles desde el lunes = lunes 14 de diciembre (3 semanas exactas)
        assertEquals(DayOfWeek.MONDAY, vence.getDayOfWeek());
        assertEquals(14, vence.getDayOfMonth());
        assertEquals(12, vence.getMonthValue());
    }

    @Test
    void registrarRechazaPorLimiteIp() {
        when(repo.countByIpOrigenAndCreadoEnAfter(anyString(), any())).thenReturn(5L);

        assertThrows(RateLimitExceededException.class,
                () -> service.registrar(requestValido(), "10.0.0.1"));
        verify(repo, never()).saveAndFlush(any());
    }

    @Test
    void registrarRechazaPorLimiteEmail() {
        when(repo.countByIpOrigenAndCreadoEnAfter(anyString(), any())).thenReturn(0L);
        when(repo.countByEmailAndCreadoEnAfter(anyString(), any())).thenReturn(3L);

        assertThrows(RateLimitExceededException.class,
                () -> service.registrar(requestValido(), "10.0.0.1"));
        verify(repo, never()).saveAndFlush(any());
    }

    @Test
    void registrarRechazaHoneypotConTexto() {
        CrearHojaRequest req = requestValido();
        req.setWebsite("http://spam.example.com");

        assertThrows(RateLimitExceededException.class,
                () -> service.registrar(req, "10.0.0.1"));
        verify(repo, never()).saveAndFlush(any());
    }

    @Test
    void responderDobleLanzaConflict() {
        HojaReclamacion h = new HojaReclamacion();
        h.setId(1L);
        h.setEstado("RESPONDIDO");
        when(repo.findById(1L)).thenReturn(Optional.of(h));

        ResponderHojaRequest req = new ResponderHojaRequest();
        req.setRespuesta("Ya respondida");

        assertThrows(IllegalStateException.class,
                () -> service.responder(1L, req, "admin@sanpollo.pe"));
    }

    @Test
    void topeGlobalPorHoraFrenaElAbusoAunqueFalsifiquenIpYCorreo() {
        when(repo.countByIpOrigenAndCreadoEnAfter(anyString(), any())).thenReturn(0L);
        when(repo.countByCreadoEnAfter(any())).thenReturn((long) LibroReclamacionesService.LIMITE_GLOBAL_HORA);

        assertThrows(RateLimitExceededException.class, () -> service.registrar(requestValido(), "203.0.113.7"));
        verify(repo, never()).saveAndFlush(any());
        verifyNoInteractions(correoService);
    }
}
