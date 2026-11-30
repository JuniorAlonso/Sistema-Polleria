package com.sistema.polleria.orders.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sistema.polleria.orders.repository.OrdenRepository;
import com.sistema.polleria.orders.repository.ProductoRepository;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Ventana de 24 horas para pedidos completados en `GET /ordenes`, fechada por `actualizadoEn`.
 *
 * Una comanda completada dentro de las últimas 24 horas (incluso si se creó antes o ayer) debe
 * aparecer en el tablero; una completada hace más de 24 horas no debe aparecer.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class CompletadosHoyTest {

    private static final String SECRETO = "sanpollo-dev-secret-key-2026-super-segura-256bits-minimo";
    private static final long CLIENTE_ID = 9901L;
    private static final long MOZO_ID = 9902L;

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private OrdenRepository ordenRepository;

    @Autowired
    private ProductoRepository productoRepository;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private final List<Long> creadas = new ArrayList<>();

    @AfterEach
    void limpiar() {
        for (Long id : creadas) {
            try {
                ordenRepository.deleteById(id);
            } catch (Exception ignored) {
                // La limpieza no debe ocultar el resultado del test.
            }
        }
        creadas.clear();
    }

    @Test
    void aparecenCompletadosDeUltimas24HorasYNoLosAnteriores() throws Exception {
        Assumptions.assumeTrue(postgresDisponible(),
                "PostgreSQL de pruebas no disponible en localhost:5433 (levanta el stack Docker)");

        Long completadaReciente = crearPedidoDelivery();
        Long completadaHace23Horas = crearPedidoDelivery();
        Long completadaHace25Horas = crearPedidoDelivery();

        LocalDateTime ahora = LocalDateTime.now();
        // Se backdatea creado_en por SQL: la entidad lo marca updatable=false.
        jdbcTemplate.update(
                "UPDATE ordenes SET creado_en = ?, actualizado_en = ?, estado = 'ENTREGADO' WHERE id = ?",
                Timestamp.valueOf(ahora.minusDays(2)),
                Timestamp.valueOf(ahora.minusMinutes(10)),
                completadaReciente);
        jdbcTemplate.update(
                "UPDATE ordenes SET creado_en = ?, actualizado_en = ?, estado = 'ENTREGADO' WHERE id = ?",
                Timestamp.valueOf(ahora.minusDays(2)),
                Timestamp.valueOf(ahora.minusHours(23)),
                completadaHace23Horas);
        jdbcTemplate.update(
                "UPDATE ordenes SET creado_en = ?, actualizado_en = ?, estado = 'ENTREGADO' WHERE id = ?",
                Timestamp.valueOf(ahora.minusDays(3)),
                Timestamp.valueOf(ahora.minusHours(25)),
                completadaHace25Horas);

        ResponseEntity<String> lista = rest.exchange("/ordenes", HttpMethod.GET,
                new HttpEntity<>(cabeceras(tokenDe(MOZO_ID, "MOZO"))), String.class);
        assertEquals(HttpStatus.OK, lista.getStatusCode(),
                "GET /ordenes debe responder 200: " + lista.getBody());

        JsonNode cuerpo = objectMapper.readTree(lista.getBody());
        assertNotNull(buscarPorId(cuerpo, completadaReciente),
                "la orden completada hace 10 minutos debe aparecer aunque se haya creado hace 2 días");
        assertNotNull(buscarPorId(cuerpo, completadaHace23Horas),
                "la orden completada hace 23 horas debe aparecer dentro de la ventana de 24 horas");
        assertNull(buscarPorId(cuerpo, completadaHace25Horas),
                "la orden completada hace 25 horas no debe aparecer fuera de la ventana de 24 horas");
    }

    private Long crearPedidoDelivery() throws Exception {
        Map<String, Object> pedido = Map.of(
                "tipo", "DELIVERY",
                "direccionEntrega", "Av. Prueba 123",
                "nombreCliente", "Cliente Completados",
                "telefonoCliente", "966000222",
                "items", List.of(Map.of("productoId", productoIdDisponible(), "cantidad", 1)));

        ResponseEntity<String> creada = rest.exchange("/ordenes", HttpMethod.POST,
                new HttpEntity<>(pedido, cabeceras(tokenDe(CLIENTE_ID, "CLIENTE"))), String.class);
        assertEquals(HttpStatus.CREATED, creada.getStatusCode(),
                "no se pudo crear el pedido de la prueba: " + creada.getBody());

        Long id = objectMapper.readTree(creada.getBody()).path("id").asLong();
        creadas.add(id);
        return id;
    }

    private JsonNode buscarPorId(JsonNode array, Long id) {
        if (array == null || !array.isArray()) return null;
        for (JsonNode nodo : array) {
            if (nodo.path("id").asLong() == id) return nodo;
        }
        return null;
    }

    private HttpHeaders cabeceras(String token) {
        HttpHeaders cabeceras = new HttpHeaders();
        cabeceras.setContentType(MediaType.APPLICATION_JSON);
        cabeceras.setBearerAuth(token);
        return cabeceras;
    }

    private String tokenDe(long userId, String rol) {
        SecretKey clave = Keys.hmacShaKeyFor(SECRETO.getBytes(StandardCharsets.UTF_8));
        return Jwts.builder()
                .subject("usuario" + userId + "@prueba.local")
                .claim("role", rol)
                .claim("userId", userId)
                .issuedAt(new java.util.Date())
                .expiration(new java.util.Date(System.currentTimeMillis() + 3_600_000))
                .signWith(clave)
                .compact();
    }

    private Long productoIdDisponible() {
        return productoRepository.findByDisponibleTrue().stream()
                .findFirst().orElseThrow(() -> new IllegalStateException("no hay productos disponibles"))
                .getId();
    }

    private boolean postgresDisponible() {
        try (Connection c = DriverManager.getConnection(
                "jdbc:postgresql://localhost:5433/polleria_test", "postgres", "postgres123")) {
            if (c.isValid(2)) {
                return true;
            }
        } catch (Exception e) {
            // Checked below so -Drequire.db=true fails loudly.
        }
        if ("true".equalsIgnoreCase(System.getProperty("require.db"))
                || "true".equalsIgnoreCase(System.getenv("REQUIRE_DB"))) {
            throw new AssertionError("PostgreSQL requerido (-Drequire.db=true) no disponible en localhost:5433");
        }
        return false;
    }
}
