package com.sistema.polleria.feedback.service;

public class RateLimitExceededException extends RuntimeException {
    public RateLimitExceededException(String mensaje) {
        super(mensaje);
    }
}
