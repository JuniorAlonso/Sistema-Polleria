package com.sistema.polleria.facturacion.controller;

import com.sistema.polleria.facturacion.dto.ConfiguracionSunatDtos.AuditoriaDto;
import com.sistema.polleria.facturacion.dto.ConfiguracionSunatDtos.ConfiguracionResponse;
import com.sistema.polleria.facturacion.dto.ConfiguracionSunatDtos.CredencialesSolRequest;
import com.sistema.polleria.facturacion.dto.ConfiguracionSunatDtos.EmisorPublico;
import com.sistema.polleria.facturacion.dto.ConfiguracionSunatDtos.EmisorRequest;
import com.sistema.polleria.facturacion.service.ConfiguracionSunatService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.time.Duration;
import java.util.List;

/**
 * Configuración SUNAT desde la web. Todo es solo ADMIN, salvo los datos públicos del emisor
 * (RUC y razón social, que salen en el footer y en los tickets).
 *
 * <p>No existe ningún endpoint que devuelva el certificado, su contraseña o la clave SOL:
 * solo se pueden reemplazar.
 */
@RestController
@RequestMapping("/facturacion")
@RequiredArgsConstructor
public class ConfiguracionSunatController {

    private final ConfiguracionSunatService configuracion;

    @GetMapping("/emisor/publico")
    public ResponseEntity<EmisorPublico> emisorPublico() {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.maxAge(Duration.ofMinutes(5)).cachePublic())
                .body(configuracion.emisorPublico());
    }

    @PreAuthorize("hasAuthority('ADMIN')")
    @GetMapping("/configuracion")
    public ResponseEntity<ConfiguracionResponse> estado() {
        return sinCache(configuracion.estado());
    }

    @PreAuthorize("hasAuthority('ADMIN')")
    @PutMapping("/configuracion/emisor")
    public ResponseEntity<ConfiguracionResponse> actualizarEmisor(@RequestBody EmisorRequest req, Authentication auth) {
        return sinCache(configuracion.actualizarEmisor(req, auth.getName()));
    }

    @PreAuthorize("hasAuthority('ADMIN')")
    @PostMapping(value = "/configuracion/certificado", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<ConfiguracionResponse> cargarCertificado(@RequestPart("archivo") MultipartFile archivo,
                                                                   @RequestParam(value = "password", required = false) String password,
                                                                   @RequestParam("passwordAdmin") String passwordAdmin,
                                                                   Authentication auth) throws IOException {
        return sinCache(configuracion.cargarCertificado(archivo.getBytes(), password, passwordAdmin, auth.getName()));
    }

    @PreAuthorize("hasAuthority('ADMIN')")
    @PutMapping("/configuracion/credenciales-sol")
    public ResponseEntity<ConfiguracionResponse> actualizarSol(@RequestBody CredencialesSolRequest req, Authentication auth) {
        return sinCache(configuracion.actualizarCredencialesSol(req, auth.getName()));
    }

    @PreAuthorize("hasAuthority('ADMIN')")
    @GetMapping("/configuracion/auditoria")
    public ResponseEntity<List<AuditoriaDto>> auditoria() {
        return sinCache(configuracion.auditoria());
    }

    private static <T> ResponseEntity<T> sinCache(T cuerpo) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(cuerpo);
    }
}
