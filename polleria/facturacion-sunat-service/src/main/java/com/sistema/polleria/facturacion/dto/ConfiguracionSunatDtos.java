package com.sistema.polleria.facturacion.dto;

import java.time.LocalDateTime;
import java.util.List;

/** DTOs de la configuración SUNAT. Ninguno lleva el certificado, su contraseña ni la clave SOL. */
public final class ConfiguracionSunatDtos {

    private ConfiguracionSunatDtos() {
    }

    public record EmisorDto(String ruc, String razonSocial, String nombreComercial, String direccion,
                            String ubigeo, String departamento, String provincia, String distrito) {
    }

    /** Datos públicos (también salen en el footer de la web): el RUC es información pública en Perú. */
    public record EmisorPublico(String ruc, String razonSocial, String nombreComercial, String direccion) {
    }

    public record CertificadoInfo(String origen, String sujeto, String emisor, String serie, LocalDateTime venceEn,
                                  Long diasParaVencer, boolean autofirmado, String rucCertificado,
                                  LocalDateTime cargadoEn, String cargadoPor, String error) {
    }

    public record SolInfo(String origen, String usuario, boolean claveConfigurada,
                          LocalDateTime actualizadoEn, String actualizadoPor) {
    }

    public record ConfiguracionResponse(EmisorDto emisor, String emisorOrigen, LocalDateTime emisorActualizadoEn,
                                        String emisorActualizadoPor, CertificadoInfo certificado, SolInfo sol,
                                        boolean cifradoDisponible, String entorno, List<String> advertencias) {
    }

    public record EmisorRequest(String ruc, String razonSocial, String nombreComercial, String direccion,
                                String ubigeo, String departamento, String provincia, String distrito,
                                String passwordAdmin) {
    }

    public record CredencialesSolRequest(String usuario, String clave, String passwordAdmin) {
    }

    public record AuditoriaDto(String accion, String detalle, String usuario, LocalDateTime fecha) {
    }
}
