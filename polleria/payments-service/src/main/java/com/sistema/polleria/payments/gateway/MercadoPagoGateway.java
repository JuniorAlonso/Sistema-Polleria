package com.sistema.polleria.payments.gateway;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mercadopago.MercadoPagoConfig;
import com.mercadopago.client.payment.PaymentClient;
import com.mercadopago.client.paymentmethod.PaymentMethodClient;
import com.mercadopago.exceptions.MPApiException;
import com.mercadopago.exceptions.MPException;
import com.mercadopago.net.MPResourceList;
import com.mercadopago.resources.paymentmethod.PaymentMethod;
import com.sistema.polleria.payments.dto.IniciarPagoRequest;
import com.sistema.polleria.payments.dto.PreferenceResponse;
import com.sistema.polleria.payments.dto.PreferenciaWebResponse;
import com.sistema.polleria.payments.entity.EstadoPago;
import com.sistema.polleria.payments.entity.MetodoPago;
import com.sistema.polleria.payments.entity.Pago;
import com.sistema.polleria.payments.repository.PagoRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@Slf4j
@Component
@RequiredArgsConstructor
public class MercadoPagoGateway implements PaymentGateway {

    private final PagoRepository pagoRepository;

    @Value("${mercadopago.webhook.url:}")
    private String webhookUrl;

    @Value("${mercadopago.back-urls.success:http://localhost:4200/checkout/success}")
    private String successUrl;

    @Value("${mercadopago.back-urls.failure:http://localhost:4200/checkout/failure}")
    private String failureUrl;

    @Value("${mercadopago.back-urls.pending:http://localhost:4200/checkout/pending}")
    private String pendingUrl;

    @Value("${mercadopago.sandbox:true}")
    private boolean sandbox;

    @Value("${mercadopago.access-token:}")
    private String accessToken;

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Override
    public boolean supports(MetodoPago metodoPago) {
        return metodoPago == MetodoPago.TARJETA || metodoPago == MetodoPago.YAPE_PLIN;
    }

    @Override
    @Transactional
    public GatewayResult procesar(IniciarPagoRequest request, Long clienteId) {
        PreferenceResponse pref = crearPreferencia(request, clienteId);
        String redirectUrl = sandbox
                ? (pref.sandboxInitPoint() != null ? pref.sandboxInitPoint() : pref.initPoint())
                : pref.initPoint();

        return new GatewayResult(
                EstadoPago.PENDIENTE,
                pref.preferenceId(),
                "Checkout Pro generado. Redirigir a pasarela Mercado Pago",
                redirectUrl
        );
    }

    @Transactional
    public PreferenceResponse crearPreferencia(IniciarPagoRequest request, Long clienteId) {
        log.info("Creando orden de Mercado Pago Checkout Pro (Orders API) para ordenId={}, clienteId={}, monto={}",
                request.ordenId(), clienteId, request.monto());

        // 1. Obtener o registrar la entidad Pago
        Optional<Pago> pagoExistente = pagoRepository.findByOrdenId(request.ordenId());
        Pago pago;
        if (pagoExistente.isPresent()) {
            pago = pagoExistente.get();
            if (pago.getEstado() == EstadoPago.APROBADO) {
                throw new IllegalStateException("La orden " + request.ordenId() + " ya tiene un pago aprobado.");
            }
            pago.setMonto(request.monto());
            pago.setMetodoPago(request.metodoPago() != null ? request.metodoPago() : MetodoPago.TARJETA);
            pago.setEstado(EstadoPago.PENDIENTE);
        } else {
            pago = new Pago();
            pago.setOrdenId(request.ordenId());
            pago.setClienteId(clienteId);
            pago.setMonto(request.monto());
            pago.setMetodoPago(request.metodoPago() != null ? request.metodoPago() : MetodoPago.TARJETA);
            pago.setEstado(EstadoPago.PENDIENTE);
        }
        pago = pagoRepository.save(pago);

        String descripcion = "Pedido #" + request.ordenId() + " - El San Pollo";
        JsonNode rootNode = crearOrdenCheckoutProEnMp(
                request.monto(),
                descripcion,
                String.valueOf(pago.getId()),
                clienteId
        );
        String orderId = rootNode.path("id").asText();
        String checkoutUrl = rootNode.path("checkout_url").asText();

        pago.setReferenciaExterna(orderId);
        pago.setDetalle("Mercado Pago Order generada: " + orderId);
        pago.setCheckoutUrl(checkoutUrl);
        pagoRepository.save(pago);

        log.info("Order Mercado Pago creada con éxito. ID: {}, checkoutUrl: {}", orderId, checkoutUrl);

        return new PreferenceResponse(
                orderId,
                checkoutUrl,
                checkoutUrl,
                pago.getId(),
                request.ordenId(),
                checkoutUrl
        );
    }

    /**
     * Generates a Mercado Pago Checkout Pro link for the web checkout without touching {@link PagoRepository},
     * so failed/abandoned attempts leave zero records in orders-service or payments-service.
     */
    public PreferenciaWebResponse crearPreferenciaWebSinRegistro(
            BigDecimal monto,
            String descripcion,
            String referenciaExterna,
            Long clienteId) {
        log.info("Creando preferencia web sin registro para ref={}, clienteId={}, monto={}",
                referenciaExterna, clienteId, monto);
        String descSegura = (descripcion != null && !descripcion.isBlank()) ? descripcion : "Pedido Web - El San Pollo";
        JsonNode rootNode = crearOrdenCheckoutProEnMp(monto, descSegura, referenciaExterna, clienteId);
        String orderId = rootNode.path("id").asText();
        String checkoutUrl = rootNode.path("checkout_url").asText();
        log.info("Preferencia web Mercado Pago creada sin registro. ID: {}, ref: {}", orderId, referenciaExterna);
        return new PreferenciaWebResponse(orderId, checkoutUrl, referenciaExterna);
    }

    private JsonNode crearOrdenCheckoutProEnMp(
            BigDecimal monto,
            String descripcion,
            String externalReference,
            Long clienteId) {
        String safeSuccessUrl = (successUrl != null && !successUrl.isBlank()) ? successUrl : "http://localhost:4200/checkout/success";
        String safeFailureUrl = (failureUrl != null && !failureUrl.isBlank()) ? failureUrl : "http://localhost:4200/checkout/failure";
        String safePendingUrl = (pendingUrl != null && !pendingUrl.isBlank()) ? pendingUrl : "http://localhost:4200/checkout/pending";

        String formattedAmount = String.format(java.util.Locale.US, "%.2f", monto);
        String token = (accessToken != null && !accessToken.isBlank())
                ? accessToken
                : MercadoPagoConfig.getAccessToken();

        if (token == null || token.isBlank()) {
            throw new IllegalStateException("Mercado Pago Access Token no configurado en el servidor");
        }

        Map<String, Object> itemMap = Map.of(
                "title", descripcion,
                "quantity", 1,
                "unit_price", formattedAmount
        );

        Map<String, Object> onlineConfig = Map.of(
                "success_url", safeSuccessUrl,
                "failure_url", safeFailureUrl,
                "pending_url", safePendingUrl,
                "auto_return", "approved"
        );

        Map<String, Object> orderPayload = new java.util.HashMap<>();
        orderPayload.put("type", "online");
        orderPayload.put("processing_mode", "manual");
        orderPayload.put("total_amount", formattedAmount);
        orderPayload.put("description", descripcion);
        orderPayload.put("external_reference", externalReference);
        orderPayload.put("expiration_time", "PT13M");
        orderPayload.put("payer", Map.of("email", "cliente" + (clienteId != null ? clienteId : "anonimo") + "@polleria.pe"));
        orderPayload.put("items", List.of(itemMap));
        orderPayload.put("config", Map.of("online", onlineConfig));

        try {
            String jsonBody = objectMapper.writeValueAsString(orderPayload);
            String idempotencyKey = UUID.randomUUID().toString();

            HttpClient httpClient = HttpClient.newBuilder()
                    .connectTimeout(Duration.ofSeconds(10))
                    .build();

            HttpRequest httpRequest = HttpRequest.newBuilder()
                    .uri(URI.create("https://api.mercadopago.com/v1/orders"))
                    .timeout(Duration.ofSeconds(10))
                    .header("Authorization", "Bearer " + token)
                    .header("X-Idempotency-Key", idempotencyKey)
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(jsonBody, StandardCharsets.UTF_8))
                    .build();

            HttpResponse<String> response = httpClient.send(httpRequest, HttpResponse.BodyHandlers.ofString());

            if (response.statusCode() >= 400) {
                log.error("Error API Mercado Pago /v1/orders (status={}): {}", response.statusCode(), response.body());
                throw new RuntimeException("Error en pasarela Mercado Pago (Orders API): " + response.body());
            }

            return objectMapper.readTree(response.body());
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            throw new RuntimeException("Llamada a Mercado Pago interrumpida", ie);
        } catch (Exception e) {
            log.error("Excepción al crear orden en Mercado Pago: {}", e.getMessage(), e);
            throw new RuntimeException("Error al conectar con Mercado Pago (Orders API): " + e.getMessage(), e);
        }
    }

    public boolean esPagoMercadoPago(Pago pago) {
        if (pago == null || pago.getMetodoPago() == com.sistema.polleria.payments.entity.MetodoPago.CONTRAENTREGA) {
            return false;
        }
        String mpPaymentId = pago.getMpPaymentId();
        if (mpPaymentId != null && mpPaymentId.matches("^\\d+$")) {
            return true;
        }
        String ref = pago.getReferenciaExterna();
        String detalle = pago.getDetalle();
        // DIN-11: nunca aceptar referencias numéricas libres escritas por cajero como ID de MP.
        return (ref != null && (ref.matches("^MP-\\d+$") || ref.startsWith("ORD")))
                || (detalle != null && detalle.toLowerCase().contains("mercado pago"));
    }

    public void procesarReembolso(Pago pago, BigDecimal monto) {
        log.info("Procesando reembolso en Mercado Pago para pagoId={}, ordenId={}", pago.getId(), pago.getOrdenId());
        if (pago.getMetodoPago() == com.sistema.polleria.payments.entity.MetodoPago.CONTRAENTREGA) {
            return;
        }

        Long mpPaymentId = null;
        String storedMpId = pago.getMpPaymentId();
        String ref = pago.getReferenciaExterna();
        try {
            if (storedMpId != null && storedMpId.matches("^\\d+$")) {
                mpPaymentId = Long.parseLong(storedMpId.trim());
            } else if (ref != null && ref.matches("^MP-\\d+$")) {
                mpPaymentId = Long.parseLong(ref.substring(3).trim());
            }
        } catch (NumberFormatException e) {
            log.warn("No se pudo extraer el ID numérico de Mercado Pago de '{}': {}", ref, e.getMessage());
        }

        if (mpPaymentId == null && (ref == null || ref.isBlank())) {
            log.warn("El pago ID={} no cuenta con ID verificado de Mercado Pago", pago.getId());
            return;
        }

        if (mpPaymentId != null) {
            try {
                PaymentClient client = new PaymentClient();
                if (monto != null) {
                    var refund = client.refund(mpPaymentId, monto);
                    log.info("Reembolso parcial exitoso en Mercado Pago: refundId={}, status={}", refund.getId(), refund.getStatus());
                } else {
                    var refund = client.refund(mpPaymentId);
                    log.info("Reembolso total exitoso en Mercado Pago: refundId={}, status={}", refund.getId(), refund.getStatus());
                }
            } catch (MPApiException apiException) {
                log.error("Error API Mercado Pago al reembolsar (status={}): {}",
                        apiException.getStatusCode(), apiException.getApiResponse().getContent());
                throw new RuntimeException("Error en Mercado Pago al procesar reembolso: " + apiException.getApiResponse().getContent(), apiException);
            } catch (MPException mpException) {
                log.error("Error SDK Mercado Pago al reembolsar: {}", mpException.getMessage());
                throw new RuntimeException("Error al conectar con Mercado Pago para reembolso: " + mpException.getMessage(), mpException);
            }
        } else {
            log.info("Pago ID={} con referencia '{}' registrado para reembolso", pago.getId(), ref);
        }
    }

    public List<PaymentMethod> listarMediosDePago() {
        try {
            PaymentMethodClient client = new PaymentMethodClient();
            MPResourceList<PaymentMethod> response = client.list();
            return response != null && response.getResults() != null ? response.getResults() : List.of();
        } catch (MPApiException apiException) {
            log.error("Error API Mercado Pago al listar medios de pago (status={}): {}",
                    apiException.getStatusCode(), apiException.getApiResponse().getContent());
            throw new RuntimeException("Error en pasarela Mercado Pago al consultar medios de pago: " + apiException.getApiResponse().getContent(), apiException);
        } catch (MPException mpException) {
            log.error("Error SDK Mercado Pago al listar medios de pago: {}", mpException.getMessage());
            throw new RuntimeException("Error al conectar con Mercado Pago para consultar medios de pago: " + mpException.getMessage(), mpException);
        }
    }
}
