package com.sistema.polleria.feedback.dto;

import jakarta.validation.constraints.*;
import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;

@Getter @Setter
public class CrearHojaRequest {

    @NotBlank @Pattern(regexp = "QUEJA|RECLAMO")
    private String tipo;

    @NotBlank @Size(max = 150)
    private String nombreCompleto;

    @NotBlank @Pattern(regexp = "DNI|CE|PAS")
    private String tipoDocumento;

    @NotBlank @Size(min = 6, max = 15)
    private String numeroDocumento;

    @NotBlank @Size(max = 250)
    private String domicilio;

    @NotBlank @Email @Size(max = 150)
    private String email;

    @NotBlank @Size(min = 7, max = 15)
    private String telefono;

    @Size(max = 150)
    private String apoderado;

    private boolean esMenorDeEdad;

    @NotBlank @Pattern(regexp = "PRODUCTO|SERVICIO")
    private String bienTipo;

    @NotBlank @Size(max = 250)
    private String bienDescripcion;

    @DecimalMin("0") @Digits(integer = 8, fraction = 2)
    private BigDecimal montoReclamado;

    @Size(max = 30)
    private String numeroPedido;

    @NotBlank @Size(max = 2000)
    private String detalle;

    @NotBlank @Size(max = 1000)
    private String pedidoConsumidor;

    @AssertTrue(message = "Debe aceptar la declaración")
    private boolean declaracionAceptada;

    /** Campo trampa honeypot — debe llegar vacío. */
    private String website;
}
