package com.sistema.polleria.payments.dto;

import java.math.BigDecimal;

public record VerificacionPagoWebResponse(
    boolean aprobado,
    String estado,
    String paymentId,
    String referenciaExterna,
    BigDecimal monto
) {}
