package com.sistema.polleria.facturacion.repository;

import com.sistema.polleria.facturacion.entity.ConfiguracionSunat;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface ConfiguracionSunatRepository extends JpaRepository<ConfiguracionSunat, Long> {

    /** Solo la versión: barato de consultar en cada envío para saber si la caché sigue vigente. */
    @Query("SELECT c.version FROM ConfiguracionSunat c WHERE c.id = 1")
    Long versionActual();
}
