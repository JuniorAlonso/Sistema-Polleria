package com.sistema.polleria.feedback.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.CreationTimestamp;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Entity
@Getter @Setter
@Table(name = "libro_reclamaciones",
    indexes = {
        @Index(name = "idx_lr_email_fecha",    columnList = "email, creado_en"),
        @Index(name = "idx_lr_ip_fecha",       columnList = "ip_origen, creado_en"),
        @Index(name = "idx_lr_estado_vence",   columnList = "estado, vence_en")
    })
public class HojaReclamacion {

    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(length = 20, unique = true)
    private String numero;

    @Column(length = 10, nullable = false)
    private String tipo;                 // QUEJA | RECLAMO

    @Column(name = "nombre_completo", length = 150, nullable = false)
    private String nombreCompleto;

    @Column(name = "tipo_documento", length = 5, nullable = false)
    private String tipoDocumento;        // DNI | CE | PAS

    @Column(name = "numero_documento", length = 15, nullable = false)
    private String numeroDocumento;

    @Column(length = 250, nullable = false)
    private String domicilio;

    @Column(length = 150, nullable = false)
    private String email;

    @Column(length = 15, nullable = false)
    private String telefono;

    @Column(length = 150)
    private String apoderado;

    @Column(name = "bien_tipo", length = 10, nullable = false)
    private String bienTipo;             // PRODUCTO | SERVICIO

    @Column(name = "bien_descripcion", length = 250, nullable = false)
    private String bienDescripcion;

    @Column(name = "monto_reclamado", precision = 10, scale = 2)
    private BigDecimal montoReclamado;

    @Column(name = "numero_pedido", length = 30)
    private String numeroPedido;

    @Column(length = 2000, nullable = false)
    private String detalle;

    @Column(name = "pedido_consumidor", length = 1000, nullable = false)
    private String pedidoConsumidor;

    @Column(length = 12, nullable = false)
    private String estado = "PENDIENTE"; // PENDIENTE | RESPONDIDO

    @CreationTimestamp
    @Column(name = "creado_en", nullable = false, updatable = false)
    private LocalDateTime creadoEn;

    @Column(name = "vence_en", nullable = false)
    private LocalDateTime venceEn;

    @Column(name = "copia_enviada_en")
    private LocalDateTime copiaEnviadaEn;

    @Column(name = "copia_intentos", nullable = false)
    private int copiaIntentos = 0;

    @Column(length = 4000)
    private String respuesta;

    @Column(name = "respondido_en")
    private LocalDateTime respondidoEn;

    @Column(name = "respondido_por", length = 150)
    private String respondidoPor;

    @Column(name = "respuesta_enviada_en")
    private LocalDateTime respuestaEnviadaEn;

    @Column(name = "respuesta_intentos", nullable = false)
    private int respuestaIntentos = 0;

    @Column(name = "ip_origen", length = 45)
    private String ipOrigen;
}
