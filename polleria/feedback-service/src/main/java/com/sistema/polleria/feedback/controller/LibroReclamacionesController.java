package com.sistema.polleria.feedback.controller;

import com.sistema.polleria.feedback.dto.CrearHojaRequest;
import com.sistema.polleria.feedback.dto.HojaResponse;
import com.sistema.polleria.feedback.dto.ResponderHojaRequest;
import com.sistema.polleria.feedback.service.LibroReclamacionesService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/feedback")
@RequiredArgsConstructor
public class LibroReclamacionesController {

    private final LibroReclamacionesService service;

    /**
     * Cuántos proxies de confianza agregan su entrada al final de X-Forwarded-For.
     * Cloud Run directo = 1 (Google añade la IP real del cliente al final). Vercel → Cloud Run = 2.
     * 0 = ignorar la cabecera y usar la IP de la conexión (sin proxy delante).
     */
    @Value("${libro.proxies-confiables:1}")
    private int proxiesConfiables = 1;

    @PostMapping("/libro-reclamaciones")
    public ResponseEntity<HojaResponse> registrar(
            @Valid @RequestBody CrearHojaRequest req,
            HttpServletRequest httpReq) {
        String ip = obtenerIp(httpReq);
        var hoja = service.registrar(req, ip);
        return ResponseEntity.status(HttpStatus.CREATED).body(HojaResponse.publica(hoja));
    }

    @GetMapping("/admin/libro-reclamaciones")
    @PreAuthorize("hasAuthority('ADMIN')")
    public ResponseEntity<List<HojaResponse>> listar() {
        var hojas = service.listarTodas();
        return ResponseEntity.ok(hojas);
    }

    @PatchMapping("/admin/libro-reclamaciones/{id}/responder")
    @PreAuthorize("hasAuthority('ADMIN')")
    public ResponseEntity<HojaResponse> responder(
            @PathVariable Long id,
            @Valid @RequestBody ResponderHojaRequest req,
            Authentication auth) {
        String responsable = auth.getName();
        var hoja = service.responder(id, req, responsable);
        return ResponseEntity.ok(HojaResponse.admin(hoja));
    }

    private String obtenerIp(HttpServletRequest req) {
        return ipCliente(req.getHeader("X-Forwarded-For"), req.getRemoteAddr(), proxiesConfiables);
    }

    /**
     * IP del cliente para el límite por IP. La PRIMERA entrada de X-Forwarded-For la escribe el propio
     * cliente (falsificable: bastaba cambiarla en cada envío para saltarse el límite). Solo son fiables
     * las entradas que añaden nuestros proxies al final, así que se cuenta desde la derecha.
     */
    static String ipCliente(String forwarded, String remoteAddr, int proxiesConfiables) {
        if (proxiesConfiables <= 0 || forwarded == null || forwarded.isBlank()) {
            return remoteAddr;
        }
        String[] partes = forwarded.split(",");
        int indice = partes.length - proxiesConfiables;
        String ip = partes[Math.max(indice, 0)].trim();
        if (ip.isEmpty() || ip.length() > 45) {
            return remoteAddr;
        }
        return ip;
    }
}
