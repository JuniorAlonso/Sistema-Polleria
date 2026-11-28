package com.sistema.polleria.facturacion.config;

import com.sistema.polleria.facturacion.service.CertificadoSunatException;
import com.sistema.polleria.facturacion.sunat.Certificado;
import com.sistema.polleria.facturacion.sunat.Emisor;
import com.sistema.polleria.facturacion.sunat.FirmadorXml;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.function.Supplier;

/**
 * Crea los objetos de SUNAT a partir de application.properties / variables de entorno.
 */
@Slf4j
@Configuration
public class SunatConfig {

    /** Emisor del .env: se usa cuando el admin no configuró uno desde la web. */
    @Bean
    public Emisor emisorEntorno(
            @Value("${sunat.emisor.ruc}") String ruc,
            @Value("${sunat.emisor.razon-social}") String razonSocial,
            @Value("${sunat.emisor.nombre-comercial}") String nombreComercial,
            @Value("${sunat.emisor.direccion}") String direccion,
            @Value("${sunat.emisor.ubigeo}") String ubigeo,
            @Value("${sunat.emisor.departamento}") String departamento,
            @Value("${sunat.emisor.provincia}") String provincia,
            @Value("${sunat.emisor.distrito}") String distrito) {
        if (!rucValido(ruc)) {
            throw new IllegalStateException("sunat.emisor.ruc (" + ruc + ") no es un RUC válido: debe tener 11 dígitos,"
                    + " empezar en 10/15/16/17/20 y tener el dígito verificador correcto."
                    + " Para el entorno BETA usa 20000000001.");
        }
        return new Emisor(ruc, razonSocial, nombreComercial, direccion, ubigeo, departamento, provincia, distrito);
    }

    private static final int[] PESOS_RUC = {5, 4, 3, 2, 7, 6, 5, 4, 3, 2};

    /**
     * Valida un RUC peruano: 11 dígitos, prefijo de contribuyente válido y dígito verificador
     * (módulo 11 con pesos 5,4,3,2,7,6,5,4,3,2).
     */
    public static boolean rucValido(String ruc) {
        if (ruc == null || !ruc.matches("(10|15|16|17|20)\\d{9}")) {
            return false;
        }
        int suma = 0;
        for (int i = 0; i < PESOS_RUC.length; i++) {
            suma += (ruc.charAt(i) - '0') * PESOS_RUC[i];
        }
        int digito = 11 - (suma % 11);
        if (digito == 10) {
            digito = 0;
        } else if (digito == 11) {
            digito = 1;
        }
        return digito == ruc.charAt(10) - '0';
    }

    /**
     * Usuario/clave SOL del .env. El RUC se antepone en el momento del envío con el emisor vigente
     * (que puede venir de la web), por eso aquí se guarda el usuario tal cual.
     */
    public record CredencialesSolEntorno(String url, String usuario, String clave) {
    }

    @Bean
    public CredencialesSolEntorno credencialesSolEntorno(
            @Value("${sunat.url}") String url,
            @Value("${sunat.usuario-sol}") String usuarioSol,
            @Value("${sunat.clave-sol}") String claveSol) {
        return new CredencialesSolEntorno(url, usuarioSol, claveSol);
    }

    /** Usuario completo que espera SUNAT: RUC + usuario secundario (sin duplicar el RUC). */
    public static String usuarioCompleto(String ruc, String usuarioSol) {
        String usuario = usuarioSol == null ? "" : usuarioSol.trim();
        return usuario.startsWith(ruc) ? usuario : ruc + usuario;
    }

    @Bean
    public Supplier<FirmadorXml> firmador(
            @Value("${sunat.certificado.base64:}") String base64,
            @Value("${sunat.certificado.ruta}") String ruta,
            @Value("${sunat.certificado.password}") String password,
            @Value("${sunat.firma.algoritmo:SHA1}") String algoritmo) {
        FirmadorXml.Algoritmo alg = FirmadorXml.Algoritmo.valueOf(algoritmo.trim().toUpperCase());
        return new Supplier<>() {
            private volatile FirmadorXml cache;

            @Override
            public FirmadorXml get() {
                FirmadorXml actual = cache;
                if (actual == null) {
                    synchronized (this) {
                        actual = cache;
                        if (actual == null) {
                            Certificado cert;
                            if (base64 != null && !base64.isBlank()) {
                                cert = Certificado.desdeBase64(base64, password);
                            } else {
                                Path archivo = Path.of(ruta);
                                if (!Files.exists(archivo)) {
                                    log.error("Certificado SUNAT no encontrado en {}", archivo.toAbsolutePath());
                                    throw new CertificadoSunatException("Certificado digital SUNAT no configurado en el servidor");
                                }
                                cert = Certificado.desdeArchivo(archivo, password);
                            }
                            actual = new FirmadorXml(cert, alg);
                            cache = actual;
                        }
                    }
                }
                return actual;
            }
        };
    }
}
