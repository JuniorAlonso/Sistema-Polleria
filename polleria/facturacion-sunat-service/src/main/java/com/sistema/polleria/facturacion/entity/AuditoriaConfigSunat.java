package com.sistema.polleria.facturacion.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;

/** Quién cambió la configuración SUNAT y cuándo. Nunca guarda valores secretos. */
@Entity
@Table(name = "auditoria_config_sunat", indexes = @Index(name = "idx_auditoria_config_sunat_fecha", columnList = "fecha"))
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AuditoriaConfigSunat {

    public static final String EMISOR_ACTUALIZADO = "EMISOR_ACTUALIZADO";
    public static final String CERTIFICADO_CARGADO = "CERTIFICADO_CARGADO";
    public static final String CLAVE_SOL_ACTUALIZADA = "CLAVE_SOL_ACTUALIZADA";
    public static final String REAUTENTICACION_FALLIDA = "REAUTENTICACION_FALLIDA";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 40)
    private String accion;

    @Column(length = 500)
    private String detalle;

    @Column(nullable = false, length = 150)
    private String usuario;

    @Column(nullable = false)
    private LocalDateTime fecha;
}
