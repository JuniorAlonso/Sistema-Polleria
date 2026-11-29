package com.sistema.polleria.auth.controller;

import com.sistema.polleria.auth.entity.User;
import com.sistema.polleria.auth.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class InternalUsuarioControllerTest {

    private final UserRepository repo = mock(UserRepository.class);
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder(4);
    private final InternalUsuarioController controller = new InternalUsuarioController(repo, encoder);

    InternalUsuarioControllerTest() {
        ReflectionTestUtils.setField(controller, "internalApiKey", "secret");
    }

    @Test
    void sinClaveInternaDevuelve403() {
        assertEquals(HttpStatus.FORBIDDEN, controller.emailDeUsuario(1L, null).getStatusCode());
        assertEquals(HttpStatus.FORBIDDEN, controller.emailDeUsuario(1L, "wrong").getStatusCode());
    }

    @Test
    void conClaveInternaDevuelveElEmail() {
        User u = new User();
        u.setEmail("cliente@test.com");
        when(repo.findById(1L)).thenReturn(Optional.of(u));

        var res = controller.emailDeUsuario(1L, "secret");

        assertEquals(HttpStatus.OK, res.getStatusCode());
        assertEquals("cliente@test.com", res.getBody().get("email"));
        assertEquals(HttpStatus.NOT_FOUND, controller.emailDeUsuario(2L, "secret").getStatusCode());
    }

    @Test
    void verificarPasswordExigeClaveInternaYCompruebaHashSinRevelarDatos() {
        User admin = new User();
        admin.setEmail("admin@test.com");
        admin.setPassword(encoder.encode("Correcta123!"));
        admin.setActive(true);
        admin.setRole(com.sistema.polleria.auth.entity.Role.ADMIN);
        when(repo.findByEmail("admin@test.com")).thenReturn(Optional.of(admin));

        assertEquals(HttpStatus.FORBIDDEN, controller.verificarPassword(
                Map.of("email", "admin@test.com", "password", "Correcta123!"), "wrong").getStatusCode());

        var ok = controller.verificarPassword(Map.of("email", "admin@test.com", "password", "Correcta123!"), "secret");
        assertEquals(true, ok.getBody().get("valido"));
        assertEquals("ADMIN", ok.getBody().get("role"));

        var mala = controller.verificarPassword(Map.of("email", "admin@test.com", "password", "otra"), "secret");
        assertEquals(Map.of("valido", false), mala.getBody());

        var inexistente = controller.verificarPassword(Map.of("email", "nadie@test.com", "password", "x"), "secret");
        assertEquals(Map.of("valido", false), inexistente.getBody());

        admin.setActive(false);
        var inactivo = controller.verificarPassword(Map.of("email", "admin@test.com", "password", "Correcta123!"), "secret");
        assertEquals(Map.of("valido", false), inactivo.getBody());
    }
}
