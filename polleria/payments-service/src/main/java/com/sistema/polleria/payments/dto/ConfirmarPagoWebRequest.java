package com.sistema.polleria.payments.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

public record ConfirmarPagoWebRequest(
    @NotNull(message = "ordenId es obligatorio")
    Long ordenId,
    @NotBlank(message = "paymentId es obligatorio")
    String paymentId,
    @NotBlank(message = "referenciaExterna es obligatoria")
    String referenciaExterna
) {}
