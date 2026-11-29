package com.sistema.polleria.facturacion.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * Configuración SUNAT cargada desde la web (una sola fila, id = 1).
 *
 * <p>Los campos vacíos significan "usar lo del .env". Los secretos (certificado, su contraseña y la
 * clave SOL) se guardan SIEMPRE cifrados con {@code CifradorSecretos} y nunca salen por la API.
 */
@Entity
@Table(name = "configuracion_sunat")
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ConfiguracionSunat {

    public static final long ID_UNICO = 1L;

    @Id
    private Long id;

    /** Cambia en cada guardado: sirve para invalidar las cachés del firmador y del cliente SOAP. */
    @Version
    private Long version;

    // --- Emisor ------------------------------------------------------------------------------------
    @Column(length = 11)
    private String ruc;
    @Column(name = "razon_social", length = 200)
    private String razonSocial;
    @Column(name = "nombre_comercial", length = 200)
    private String nombreComercial;
    @Column(length = 250)
    private String direccion;
    @Column(length = 6)
    private String ubigeo;
    @Column(length = 60)
    private String departamento;
    @Column(length = 60)
    private String provincia;
    @Column(length = 60)
    private String distrito;
    @Column(name = "emisor_actualizado_en")
    private LocalDateTime emisorActualizadoEn;
    @Column(name = "emisor_actualizado_por", length = 150)
    private String emisorActualizadoPor;

    // --- Certificado digital (cifrado) ------------------------------------------------------------
    @Column(name = "cert_cifrado", columnDefinition = "bytea")
    private byte[] certCifrado;
    @Column(name = "cert_password_cifrado", columnDefinition = "bytea")
    private byte[] certPasswordCifrado;
    @Column(name = "cert_sujeto", length = 500)
    private String certSujeto;
    @Column(name = "cert_emisor", length = 500)
    private String certEmisor;
    @Column(name = "cert_serie", length = 100)
    private String certSerie;
    @Column(name = "cert_vence_en")
    private LocalDateTime certVenceEn;
    @Column(name = "cert_cargado_en")
    private LocalDateTime certCargadoEn;
    @Column(name = "cert_cargado_por", length = 150)
    private String certCargadoPor;

    // --- Credenciales SOL (la clave va cifrada) ---------------------------------------------------
    /** Usuario secundario SIN el RUC delante (p. ej. MODDATOS). No es secreto. */
    @Column(name = "sol_usuario", length = 30)
    private String solUsuario;
    @Column(name = "sol_clave_cifrada", columnDefinition = "bytea")
    private byte[] solClaveCifrada;
    @Column(name = "sol_actualizado_en")
    private LocalDateTime solActualizadoEn;
    @Column(name = "sol_actualizado_por", length = 150)
    private String solActualizadoPor;

    public boolean tieneEmisor() {
        return ruc != null && !ruc.isBlank();
    }

    public boolean tieneCertificado() {
        return certCifrado != null && certPasswordCifrado != null;
    }

    public boolean tieneCredencialesSol() {
        return solUsuario != null && !solUsuario.isBlank() && solClaveCifrada != null;
    }
}
