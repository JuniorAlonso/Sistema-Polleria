package com.sistema.polleria.feedback.service;

import com.sistema.polleria.feedback.entity.HojaReclamacion;
import com.sistema.polleria.feedback.repository.HojaReclamacionRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mail.MailSendException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class LibroCorreoServiceTest {

    @Mock
    private JavaMailSender mailSender;

    @Mock
    private HojaReclamacionRepository repo;

    @Mock
    private ProveedorLibroService proveedor;

    @InjectMocks
    private LibroCorreoService correoService;

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(correoService, "remitente", "no-reply@sanpollo.pe");
        org.mockito.Mockito.lenient().when(proveedor.actual())
                .thenReturn(new ProveedorLibroService.Proveedor("POLLERIA SAN POLLO DE ICA S.A.C.", "20000000001"));
        ReflectionTestUtils.setField(correoService, "domicilio", "Av. Los Maestros 450, Ica, Perú");
    }

    private HojaReclamacion hojaMuestra() {
        HojaReclamacion h = new HojaReclamacion();
        h.setId(1L);
        h.setNumero("LR-2026-000001");
        h.setTipo("RECLAMO");
        h.setNombreCompleto("Carlos Mendoza");
        h.setTipoDocumento("DNI");
        h.setNumeroDocumento("45678912");
        h.setDomicilio("Av. Los Maestros 320, Ica");
        h.setEmail("carlos@example.com");
        h.setTelefono("987654321");
        h.setBienTipo("PRODUCTO");
        h.setBienDescripcion("1 Pollo a la brasa");
        h.setDetalle("Llegó frío");
        h.setPedidoConsumidor("Reposición");
        h.setCreadoEn(LocalDateTime.of(2026, 11, 28, 12, 0));
        h.setVenceEn(LocalDateTime.of(2026, 12, 18, 12, 0));
        return h;
    }

    @Test
    void enviarCopiaConstruyeContenidoYMarcaEnviado() {
        HojaReclamacion h = hojaMuestra();
        when(repo.findById(1L)).thenReturn(Optional.of(h));

        correoService.enviarCopia(1L);

        ArgumentCaptor<SimpleMailMessage> captor = ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(mailSender).send(captor.capture());
        SimpleMailMessage msg = captor.getValue();
        assertEquals("carlos@example.com", msg.getTo()[0]);
        assertTrue(msg.getSubject().contains("LR-2026-000001"));
        assertTrue(msg.getText().contains("15 días hábiles"));
        assertTrue(msg.getText().contains("POLLERIA SAN POLLO DE ICA S.A.C. | RUC: 20000000001"),
                "usa el mismo emisor que las boletas SUNAT");
        assertTrue(msg.getSubject().contains("POLLERIA SAN POLLO DE ICA S.A.C."));
        assertNotNull(h.getCopiaEnviadaEn());
        verify(repo).save(h);
    }

    @Test
    void enviarCopiaNoPropagaFalloSmtpEIncrementaIntentos() {
        HojaReclamacion h = hojaMuestra();
        when(repo.findById(1L)).thenReturn(Optional.of(h));
        doThrow(new MailSendException("SMTP down")).when(mailSender).send(any(SimpleMailMessage.class));

        assertDoesNotThrow(() -> correoService.enviarCopia(1L));
        assertNull(h.getCopiaEnviadaEn());
        assertEquals(1, h.getCopiaIntentos());
        verify(repo).save(h);
    }

    @Test
    void enviarCopiaRespetaTopeDeCincoIntentos() {
        HojaReclamacion h = hojaMuestra();
        h.setCopiaIntentos(5);
        when(repo.findById(1L)).thenReturn(Optional.of(h));

        correoService.enviarCopia(1L);

        verify(mailSender, never()).send(any(SimpleMailMessage.class));
        verify(repo, never()).save(any());
    }
}
