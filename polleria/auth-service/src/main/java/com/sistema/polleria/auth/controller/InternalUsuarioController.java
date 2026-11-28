package com.sistema.polleria.auth.controller;

import com.sistema.polleria.auth.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.bind.annotation.*;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Map;

/** Service-to-service lookups. Every endpoint requires the internal API key; never used by browsers. */
@RestController
@RequestMapping("/auth/internal")
@RequiredArgsConstructor
public class InternalUsuarioController {

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;

    @Value("${internal.api-key:}")
    private String internalApiKey;

    /** E-mail of a registered user, used by orders-service to block it on PEDIDO_FANTASMA. */
    @GetMapping("/usuarios/{id}/email")
    public ResponseEntity<Map<String, String>> emailDeUsuario(
            @PathVariable Long id,
            @RequestHeader(value = "X-Internal-Key", required = false) String claveInterna) {
        if (!esLlamadaInterna(claveInterna)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }
        return userRepository.findById(id)
                .filter(u -> u.getEmail() != null && !u.getEmail().isBlank())
                .map(u -> ResponseEntity.ok(Map.of("email", u.getEmail())))
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    /**
     * Re-autenticación para acciones sensibles (p. ej. cambiar el certificado SUNAT desde la web).
     * Solo compara la contraseña: no emite tokens, no envía 2FA y no cuenta como intento de login,
     * así un fallo aquí no bloquea la IP del microservicio que llama. El que llama limita los intentos.
     */
    @PostMapping("/verificar-password")
    public ResponseEntity<Map<String, Object>> verificarPassword(
            @RequestBody(required = false) Map<String, String> body,
            @RequestHeader(value = "X-Internal-Key", required = false) String claveInterna) {
        if (!esLlamadaInterna(claveInterna)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }
        String email = body == null ? null : body.get("email");
        String password = body == null ? null : body.get("password");
        if (email == null || email.isBlank() || password == null || password.isEmpty() || password.length() > 200) {
            return ResponseEntity.ok(Map.of("valido", false));
        }
        return userRepository.findByEmail(email.trim())
                .filter(u -> u.isEnabled() && u.getPassword() != null && passwordEncoder.matches(password, u.getPassword()))
                .<ResponseEntity<Map<String, Object>>>map(u -> ResponseEntity.ok(Map.of(
                        "valido", true, "role", u.getRole() == null ? "" : u.getRole().name())))
                .orElseGet(() -> ResponseEntity.ok(Map.of("valido", false)));
    }

    private boolean esLlamadaInterna(String claveInterna) {
        return internalApiKey != null && !internalApiKey.isBlank() && claveInterna != null
                && MessageDigest.isEqual(internalApiKey.getBytes(StandardCharsets.UTF_8),
                                         claveInterna.getBytes(StandardCharsets.UTF_8));
    }
}
