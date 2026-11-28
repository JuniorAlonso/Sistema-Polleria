package com.sistema.polleria.facturacion.repository;

import com.sistema.polleria.facturacion.entity.AuditoriaConfigSunat;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface AuditoriaConfigSunatRepository extends JpaRepository<AuditoriaConfigSunat, Long> {
    List<AuditoriaConfigSunat> findAllByOrderByFechaDesc(Pageable pageable);
}
