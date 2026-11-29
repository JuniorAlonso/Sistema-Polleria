package com.sistema.polleria.facturacion.service;

import com.sistema.polleria.facturacion.entity.AuditoriaConfigSunat;
import com.sistema.polleria.facturacion.repository.AuditoriaConfigSunatRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.net.http.HttpClient;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Pide de nuevo la contraseña del ADMIN antes de cambiar datos SUNAT sensibles.
 *
 * <p>Consulta {@code POST /auth/internal/verificar-password} de auth-service (con la clave interna),
 * que solo compara la contraseña: no envía 2FA ni bloquea la IP. Para frenar ataques por fuerza bruta,
 * aquí se permiten como máximo {@value #MAX_FALLOS} fallos por usuario cada 15 minutos.
 */
@Slf4j
@Component
public class VerificadorAdmin {

    static final int MAX_FALLOS = 5;
    static final Duration VENTANA = Duration.ofMinutes(15);

    private final RestClient auth;
    private final String claveInterna;
    private final AuditoriaConfigSunatRepository auditoria;
    private final Map<String, Deque<Instant>> fallos = new ConcurrentHashMap<>();

    public VerificadorAdmin(@Value("${auth.service.url:http://localhost:8081}") String authUrl,
                            @Value("${internal.api-key:}") String claveInterna,
                            AuditoriaConfigSunatRepository auditoria) {
        HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
        JdkClientHttpRequestFactory fabrica = new JdkClientHttpRequestFactory(http);
        fabrica.setReadTimeout(Duration.ofSeconds(8));
        this.auth = RestClient.builder().baseUrl(authUrl).requestFactory(fabrica).build();
        this.claveInterna = claveInterna;
        this.auditoria = auditoria;
    }

    public void verificar(String email, String password) {
        if (email == null || email.isBlank()) {
            throw new ReautenticacionFallidaException(403, "La sesión no identifica al usuario.");
        }
        if (password == null || password.isBlank()) {
            throw new IllegalArgumentException("Escribe tu contraseña de administrador para confirmar el cambio.");
        }
        if (claveInterna == null || claveInterna.isBlank()) {
            throw new ConfiguracionNoDisponibleException("El servidor no tiene INTERNAL_API_KEY: no se puede verificar"
                    + " la contraseña del administrador.");
        }
        String llave = email.trim().toLowerCase(Locale.ROOT);
        Deque<Instant> intentos = fallos.computeIfAbsent(llave, k -> new ArrayDeque<>());
        synchronized (intentos) {
            Instant limite = Instant.now().minus(VENTANA);
            while (!intentos.isEmpty() && intentos.peekFirst().isBefore(limite)) {
                intentos.pollFirst();
            }
            if (intentos.size() >= MAX_FALLOS) {
                throw new ReautenticacionFallidaException(429,
                        "Demasiados intentos con contraseña incorrecta. Espera 15 minutos e inténtalo de nuevo.");
            }
        }

        if (!consultar(email.trim(), password)) {
            synchronized (intentos) {
                intentos.addLast(Instant.now());
            }
            auditoria.save(AuditoriaConfigSunat.builder()
                    .accion(AuditoriaConfigSunat.REAUTENTICACION_FALLIDA)
                    .detalle("Contraseña incorrecta al intentar cambiar la configuración SUNAT")
                    .usuario(llave)
                    .fecha(LocalDateTime.now(FacturacionService.ZONA_LIMA))
                    .build());
            log.warn("Re-autenticación SUNAT fallida para {}", llave);
            throw new ReautenticacionFallidaException(403, "La contraseña de administrador no es correcta.");
        }
        fallos.remove(llave);
    }

    /** true si auth-service confirma la contraseña y el usuario sigue siendo ADMIN. */
    protected boolean consultar(String email, String password) {
        try {
            Map<?, ?> respuesta = auth.post().uri("/auth/internal/verificar-password")
                    .header("X-Internal-Key", claveInterna)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("email", email, "password", password))
                    .retrieve()
                    .body(Map.class);
            return respuesta != null
                    && Boolean.TRUE.equals(respuesta.get("valido"))
                    && "ADMIN".equals(respuesta.get("role"));
        } catch (Exception e) {
            log.warn("No se pudo verificar la contraseña en auth-service: {}", e.getMessage());
            throw new ServiciosInternos.ServicioNoDisponibleException(
                    "No se pudo verificar la contraseña: auth-service no responde. Inténtalo en unos segundos.");
        }
    }
}
