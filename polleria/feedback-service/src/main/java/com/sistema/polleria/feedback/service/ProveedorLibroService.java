package com.sistema.polleria.feedback.service;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

import java.net.http.HttpClient;
import java.time.Duration;
import java.time.Instant;

/**
 * Datos del proveedor que van en el Libro de Reclamaciones (razón social y RUC).
 *
 * <p>Se toman del MISMO emisor configurado para la facturación SUNAT
 * ({@code GET /facturacion/emisor/publico}), así la constancia que recibe el consumidor coincide
 * con sus boletas y facturas, aunque el admin cambie el RUC desde la web. Si facturacion-sunat-service
 * no responde se usan las propiedades {@code libro.proveedor.*}. Caché de 5 minutos.
 */
@Slf4j
@Service
public class ProveedorLibroService {

    static final Duration CACHE = Duration.ofMinutes(5);

    public record Proveedor(String razonSocial, String ruc) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record EmisorPublico(String ruc, String razonSocial) {
    }

    private final RestClient facturacion;
    private final Proveedor respaldo;
    private volatile Proveedor cache;
    private volatile Instant cacheHasta = Instant.EPOCH;

    public ProveedorLibroService(@Value("${facturacion.service.url:http://localhost:8089}") String facturacionUrl,
                                 @Value("${libro.proveedor.razon-social:POLLERIA SAN POLLO DE ICA S.A.C.}") String razonSocial,
                                 @Value("${libro.proveedor.ruc:20000000001}") String ruc) {
        HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
        JdkClientHttpRequestFactory fabrica = new JdkClientHttpRequestFactory(http);
        fabrica.setReadTimeout(Duration.ofSeconds(3));
        this.facturacion = RestClient.builder().baseUrl(facturacionUrl).requestFactory(fabrica).build();
        this.respaldo = new Proveedor(razonSocial, ruc);
    }

    public Proveedor actual() {
        Proveedor c = cache;
        if (c != null && Instant.now().isBefore(cacheHasta)) {
            return c;
        }
        Proveedor leido = consultar();
        if (leido != null) {
            cache = leido;
            cacheHasta = Instant.now().plus(CACHE);
            return leido;
        }
        return c != null ? c : respaldo;
    }

    /** null si facturación no responde o devuelve datos incompletos. */
    protected Proveedor consultar() {
        try {
            EmisorPublico e = facturacion.get().uri("/facturacion/emisor/publico").retrieve().body(EmisorPublico.class);
            if (e != null && e.ruc() != null && e.ruc().matches("\\d{11}")
                    && e.razonSocial() != null && !e.razonSocial().isBlank()) {
                return new Proveedor(e.razonSocial().trim(), e.ruc());
            }
        } catch (Exception ex) {
            log.warn("No se pudo leer el emisor de facturacion-sunat-service, se usan libro.proveedor.*: {}", ex.getMessage());
        }
        return null;
    }
}
