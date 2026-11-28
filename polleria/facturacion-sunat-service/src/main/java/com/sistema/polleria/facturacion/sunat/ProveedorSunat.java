package com.sistema.polleria.facturacion.sunat;

/**
 * Entrega los datos SUNAT vigentes en el momento del envío: emisor, firmador (certificado) y cliente SOAP
 * (usuario/clave SOL). La implementación real los toma de la configuración web y, si no hay, del .env.
 */
public interface ProveedorSunat {

    Emisor emisor();

    FirmadorXml firmador();

    ClienteSunat clienteSunat();

    /** Proveedor con valores fijos (pruebas). */
    static ProveedorSunat fijo(Emisor emisor, FirmadorXml firmador, ClienteSunat cliente) {
        return new ProveedorSunat() {
            @Override
            public Emisor emisor() {
                return emisor;
            }

            @Override
            public FirmadorXml firmador() {
                return firmador;
            }

            @Override
            public ClienteSunat clienteSunat() {
                return cliente;
            }
        };
    }
}
