package com.sistema.polleria.facturacion.service;

/** Falta configuración del servidor (clave de cifrado, clave interna...). Se responde 503. */
public class ConfiguracionNoDisponibleException extends RuntimeException {
    public ConfiguracionNoDisponibleException(String mensaje) {
        super(mensaje);
    }
}
