package com.sistema.polleria.feedback.service;

import com.sistema.polleria.feedback.repository.HojaReclamacionRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;

@Slf4j
@Component
@RequiredArgsConstructor
public class LibroCorreoScheduler {

    private final HojaReclamacionRepository repo;
    private final LibroCorreoService correoService;

    @Scheduled(fixedDelay = 300_000)
    public void reintentarCopias() {
        LocalDateTime umbral = LocalDateTime.now().minusMinutes(2);
        var pendientes = repo.findCopiaPendiente(umbral);
        if (!pendientes.isEmpty()) {
            log.info("Reintentando copia de {} hojas", pendientes.size());
            pendientes.forEach(h -> correoService.enviarCopia(h.getId()));
        }
    }

    @Scheduled(fixedDelay = 300_000)
    public void reintentarRespuestas() {
        var pendientes = repo.findRespuestaPendiente();
        if (!pendientes.isEmpty()) {
            log.info("Reintentando respuesta de {} hojas", pendientes.size());
            pendientes.forEach(h -> correoService.enviarRespuesta(h.getId()));
        }
    }
}
