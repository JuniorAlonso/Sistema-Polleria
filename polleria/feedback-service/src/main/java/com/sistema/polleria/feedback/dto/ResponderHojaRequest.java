package com.sistema.polleria.feedback.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.Setter;

@Getter @Setter
public class ResponderHojaRequest {
    @NotBlank @Size(max = 4000)
    private String respuesta;
}
