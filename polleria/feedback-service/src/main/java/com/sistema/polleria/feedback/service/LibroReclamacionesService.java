package com.sistema.polleria.feedback.service;

import com.sistema.polleria.feedback.dto.CrearHojaRequest;
import com.sistema.polleria.feedback.dto.HojaResponse;
import com.sistema.polleria.feedback.dto.ResponderHojaRequest;
import com.sistema.polleria.feedback.entity.HojaReclamacion;
import com.sistema.polleria.feedback.repository.HojaReclamacionRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.DayOfWeek;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.NoSuchElementException;

@Slf4j
@Service
@RequiredArgsConstructor
public class LibroReclamacionesService {

    private final HojaReclamacionRepository repo;
    private final LibroCorreoService correoService;

    private static final int LIMITE_IP_HORA    = 5;
    private static final int LIMITE_EMAIL_DIA  = 3;
    /**
     * Red de seguridad: aunque alguien falsifique IPs y correos, el servicio no envía más de
     * este número de copias por hora (cada hoja manda un correo al email que escribe el usuario).
     */
    static final int LIMITE_GLOBAL_HORA = 30;
    private static final ZoneId LIMA           = ZoneId.of("America/Lima");

    @Transactional
    public HojaReclamacion registrar(CrearHojaRequest req, String ip) {
        // Honeypot
        if (req.getWebsite() != null && !req.getWebsite().isBlank()) {
            throw new RateLimitExceededException("Por favor use el libro físico disponible en nuestro local.");
        }
        // Rate limits
        LocalDateTime ahora = LocalDateTime.now(LIMA);
        if (repo.countByIpOrigenAndCreadoEnAfter(ip, ahora.minusHours(1)) >= LIMITE_IP_HORA) {
            throw new RateLimitExceededException("Límite de envíos por IP alcanzado. Use el libro físico disponible en nuestro local.");
        }
        if (repo.countByCreadoEnAfter(ahora.minusHours(1)) >= LIMITE_GLOBAL_HORA) {
            log.warn("Libro de Reclamaciones: tope global de {} hojas/hora alcanzado (posible abuso)", LIMITE_GLOBAL_HORA);
            throw new RateLimitExceededException("El Libro de Reclamaciones virtual recibe muchas solicitudes en este momento."
                    + " Inténtelo en unos minutos o use el libro físico disponible en nuestro local.");
        }
        if (repo.countByEmailAndCreadoEnAfter(req.getEmail(), ahora.minusDays(1)) >= LIMITE_EMAIL_DIA) {
            throw new RateLimitExceededException("Límite de envíos por correo alcanzado. Use el libro físico disponible en nuestro local.");
        }
        // Validación documento y apoderado
        validarDocumento(req);
        if (req.isEsMenorDeEdad() && (req.getApoderado() == null || req.getApoderado().isBlank())) {
            throw new IllegalArgumentException("El nombre del apoderado es obligatorio para menores de edad.");
        }

        HojaReclamacion h = new HojaReclamacion();
        h.setTipo(req.getTipo());
        h.setNombreCompleto(req.getNombreCompleto());
        h.setTipoDocumento(req.getTipoDocumento());
        h.setNumeroDocumento(req.getNumeroDocumento());
        h.setDomicilio(req.getDomicilio());
        h.setEmail(req.getEmail());
        h.setTelefono(req.getTelefono());
        h.setApoderado(req.isEsMenorDeEdad() ? req.getApoderado() : null);
        h.setBienTipo(req.getBienTipo());
        h.setBienDescripcion(req.getBienDescripcion());
        h.setMontoReclamado(req.getMontoReclamado());
        h.setNumeroPedido(req.getNumeroPedido());
        h.setDetalle(req.getDetalle());
        h.setPedidoConsumidor(req.getPedidoConsumidor());
        h.setVenceEn(sumarDiasHabiles(ahora, 15));
        h.setIpOrigen(ip);

        HojaReclamacion guardada = repo.saveAndFlush(h);
        guardada.setNumero(String.format("LR-%d-%06d", ahora.getYear(), guardada.getId()));
        repo.save(guardada);

        Long id = guardada.getId();
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void afterCommit() { correoService.enviarCopia(id); }
        });

        return guardada;
    }

    @Transactional
    public HojaReclamacion responder(Long id, ResponderHojaRequest req, String responsable) {
        HojaReclamacion h = repo.findById(id)
                .orElseThrow(() -> new NoSuchElementException("Hoja no encontrada: " + id));
        if ("RESPONDIDO".equals(h.getEstado())) {
            throw new IllegalStateException("Esta hoja ya fue respondida.");
        }
        h.setRespuesta(req.getRespuesta());
        h.setRespondidoEn(LocalDateTime.now(LIMA));
        h.setRespondidoPor(responsable);
        h.setEstado("RESPONDIDO");
        HojaReclamacion guardada = repo.save(h);

        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void afterCommit() { correoService.enviarRespuesta(id); }
        });

        return guardada;
    }

    public List<HojaResponse> listarTodas() {
        return repo.findAllByOrderByVenceEnAsc().stream()
                .map(HojaResponse::admin)
                .toList();
    }

    static LocalDateTime sumarDiasHabiles(LocalDateTime desde, int diasHabiles) {
        LocalDateTime resultado = desde;
        int sumados = 0;
        while (sumados < diasHabiles) {
            resultado = resultado.plusDays(1);
            DayOfWeek dow = resultado.getDayOfWeek();
            if (dow != DayOfWeek.SATURDAY && dow != DayOfWeek.SUNDAY) {
                sumados++;
            }
        }
        return resultado;
    }

    private void validarDocumento(CrearHojaRequest req) {
        String num = req.getNumeroDocumento();
        switch (req.getTipoDocumento()) {
            case "DNI" -> { if (!num.matches("\\d{8}")) throw new IllegalArgumentException("DNI debe tener exactamente 8 dígitos."); }
            case "CE"  -> { if (!num.matches("[A-Za-z0-9]{9,12}")) throw new IllegalArgumentException("CE debe tener entre 9 y 12 caracteres alfanuméricos."); }
            case "PAS" -> { if (!num.matches("[A-Za-z0-9]{6,12}")) throw new IllegalArgumentException("Pasaporte debe tener entre 6 y 12 caracteres."); }
        }
    }
}
