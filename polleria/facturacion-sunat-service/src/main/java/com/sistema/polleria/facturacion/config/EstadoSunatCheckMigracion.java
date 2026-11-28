package com.sistema.polleria.facturacion.config;

import com.sistema.polleria.facturacion.entity.EstadoSunat;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.stream.Collectors;

/**
 * Hibernate 6 crea {@code CHECK (estado IN (...))} con los valores del enum cuando crea la tabla,
 * pero {@code ddl-auto=update} no lo actualiza si luego se agrega un estado (REGISTRADO).
 * Sin esto, en una base ya existente guardar REGISTRADO fallaría. Es idempotente.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class EstadoSunatCheckMigracion implements ApplicationRunner {

    static final String CONSTRAINT = "envios_sunat_estado_check";

    private final JdbcTemplate jdbc;

    @Override
    public void run(ApplicationArguments args) {
        String valores = Arrays.stream(EstadoSunat.values())
                .map(e -> "'" + e.name() + "'")
                .collect(Collectors.joining(","));
        try {
            jdbc.execute("ALTER TABLE envios_sunat DROP CONSTRAINT IF EXISTS " + CONSTRAINT);
            jdbc.execute("ALTER TABLE envios_sunat ADD CONSTRAINT " + CONSTRAINT
                    + " CHECK (estado IN (" + valores + "))");
            log.info("Constraint {} actualizado con estados: {}", CONSTRAINT, valores);
        } catch (RuntimeException e) {
            log.warn("No se pudo actualizar el constraint {}: {}", CONSTRAINT, e.getMessage());
        }
    }
}
