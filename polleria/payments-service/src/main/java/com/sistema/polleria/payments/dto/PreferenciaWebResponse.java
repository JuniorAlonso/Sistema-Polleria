package com.sistema.polleria.payments.dto;

public record PreferenciaWebResponse(
    String preferenceId,
    String checkoutUrl,
    String referenciaExterna
) {}
