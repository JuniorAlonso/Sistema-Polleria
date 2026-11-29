package com.sistema.polleria.feedback.controller;

import com.sistema.polleria.feedback.dto.CrearHojaRequest;
import com.sistema.polleria.feedback.dto.HojaResponse;
import com.sistema.polleria.feedback.dto.ResponderHojaRequest;
import com.sistema.polleria.feedback.service.LibroReclamacionesService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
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
        String forwarded = req.getHeader("X-Forwarded-For");
        if (forwarded != null && !forwarded.isBlank()) {
            return forwarded.split(",")[0].trim();
        }
        return req.getRemoteAddr();
    }
}
