package com.sistema.polleria.facturacion.service;

/**
 * La contraseña del admin no coincide (403) o hubo demasiados intentos (429).
 * No se usa 401 para que el frontend no lo confunda con una sesión vencida.
 */
public class ReautenticacionFallidaException extends RuntimeException {

    private final int status;

    public ReautenticacionFallidaException(int status, String mensaje) {
        super(mensaje);
        this.status = status;
    }

    public int getStatus() {
        return status;
    }
}
