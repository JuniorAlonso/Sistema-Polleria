package com.sistema.polleria.feedback.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sistema.polleria.feedback.config.SecurityConfig;
import com.sistema.polleria.feedback.dto.CrearHojaRequest;
import com.sistema.polleria.feedback.entity.HojaReclamacion;
import com.sistema.polleria.feedback.filter.JwtAuthFilter;
import com.sistema.polleria.feedback.service.LibroReclamacionesService;
import com.sistema.polleria.feedback.service.RateLimitExceededException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.LocalDateTime;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(LibroReclamacionesController.class)
@Import({SecurityConfig.class, JwtAuthFilter.class, GlobalExceptionHandler.class})
@TestPropertySource(properties = {
        "jwt.secret=sanpollo-dev-secret-key-2026-super-segura-256bits-minimo",
        "cors.allowed-origins=http://localhost:4200",
        "app.cors.allow-loopback=true"
})
class LibroReclamacionesControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @MockitoBean
    private LibroReclamacionesService service;

    private CrearHojaRequest requestValido() {
        CrearHojaRequest req = new CrearHojaRequest();
        req.setTipo("QUEJA");
        req.setNombreCompleto("Ana Gómez");
        req.setTipoDocumento("DNI");
        req.setNumeroDocumento("12345678");
        req.setDomicilio("Calle Lima 100, Ica");
        req.setEmail("ana@example.com");
        req.setTelefono("987654321");
        req.setBienTipo("SERVICIO");
        req.setBienDescripcion("Atención en salón");
        req.setDetalle("Demora excesiva");
        req.setPedidoConsumidor("Disculpas del caso");
        req.setDeclaracionAceptada(true);
        return req;
    }

    @Test
    void postPublicoResponde201() throws Exception {
        HojaReclamacion h = new HojaReclamacion();
        h.setNumero("LR-2026-000001");
        h.setEmail("ana@example.com");
        h.setCreadoEn(LocalDateTime.now());
        h.setVenceEn(LocalDateTime.now().plusDays(21));
        when(service.registrar(any(), anyString())).thenReturn(h);

        mockMvc.perform(post("/feedback/libro-reclamaciones")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(requestValido())))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.numero").value("LR-2026-000001"))
                .andExpect(jsonPath("$.email").value("ana@example.com"));
    }

    @Test
    void postInvalidoResponde400() throws Exception {
        CrearHojaRequest req = requestValido();
        req.setEmail("correo-invalido");

        mockMvc.perform(post("/feedback/libro-reclamaciones")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").exists());
    }

    @Test
    void postRateLimitResponde429() throws Exception {
        when(service.registrar(any(), anyString()))
                .thenThrow(new RateLimitExceededException("Límite alcanzado"));

        mockMvc.perform(post("/feedback/libro-reclamaciones")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(requestValido())))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.error").value("Límite alcanzado"));
    }

    @Test
    void getAdminSinSesionResponde401o403() throws Exception {
        mockMvc.perform(get("/feedback/admin/libro-reclamaciones"))
                .andExpect(status().isForbidden());
    }

    @Test
    @WithMockUser(authorities = "CLIENTE")
    void getAdminConRolClienteResponde403() throws Exception {
        mockMvc.perform(get("/feedback/admin/libro-reclamaciones"))
                .andExpect(status().isForbidden());
    }

    @Test
    @WithMockUser(authorities = "ADMIN")
    void getAdminConRolAdminResponde200() throws Exception {
        when(service.listarTodas()).thenReturn(List.of());

        mockMvc.perform(get("/feedback/admin/libro-reclamaciones"))
                .andExpect(status().isOk());
    }
}
