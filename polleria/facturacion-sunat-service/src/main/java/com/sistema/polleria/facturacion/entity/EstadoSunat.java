package com.sistema.polleria.facturacion.entity;

/** Estado del comprobante ante SUNAT. */
public enum EstadoSunat {
    /** Envío en curso hacia SUNAT (evita duplicados concurrentes sin retener conexión DB). */
    ENVIANDO,
    /** SUNAT lo aceptó: el comprobante es válido. */
    ACEPTADO,
    /** Aceptado, pero SUNAT dejó observaciones (también es válido). */
    OBSERVADO,
    /** SUNAT lo rechazó: hay que corregir y reenviar. */
    RECHAZADO,
    /** No se pudo comunicar con SUNAT (caído, sin internet). Se puede reintentar. */
    ERROR,
    /**
     * SUNAT respondió 1033: ya tiene registrado un comprobante con esta serie-número.
     * Pasa típicamente cuando un envío anterior se cortó (quedó en ERROR) pero SUNAT sí lo recibió.
     * No hay CDR local, así que hay que verificarlo en la consulta de validez de SUNAT.
     * Reenviarlo no sirve: SUNAT respondería 1033 otra vez.
     */
    REGISTRADO;

    /** Código del soap:Fault "El comprobante fue registrado previamente con otros datos". */
    public static final String CODIGO_YA_REGISTRADO = "1033";

    /** Aceptado u observado: ya existe para SUNAT con CDR (permite ticket con QR). */
    public boolean esDefinitivo() {
        return this == ACEPTADO || this == OBSERVADO;
    }

    /** No debe volver a enviarse a SUNAT: aceptado, observado o ya registrado (1033). */
    public boolean bloqueaReenvio() {
        return esDefinitivo() || this == REGISTRADO;
    }
}
