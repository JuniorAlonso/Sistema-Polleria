package com.sistema.polleria.feedback.service;

import com.sistema.polleria.feedback.entity.HojaReclamacion;
import com.sistema.polleria.feedback.repository.HojaReclamacionRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.MailException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

@Slf4j
@Service
@RequiredArgsConstructor
public class LibroCorreoService {

    private final JavaMailSender mailSender;
    private final HojaReclamacionRepository repo;
    /** Razón social y RUC del emisor SUNAT (mismos datos que las boletas). */
    private final ProveedorLibroService proveedor;

    @Value("${spring.mail.username:}")
    private String remitente;

    @Value("${libro.proveedor.domicilio:Av. Los Maestros 450, Ica, Perú}")
    private String domicilio;

    private static final DateTimeFormatter FMT = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm");

    /**
     * Se ejecuta de forma síncrona tras el commit (sin @Async) porque feedback-service corre en
     * AWS Lambda: al responder HTTP, Lambda congela el contenedor y un hilo @Async se corta antes
     * de completar el envío SMTP. Los fallos SMTP se capturan aquí para nunca tumbar el registro.
     */
    public void enviarCopia(Long id) {
        repo.findById(id).ifPresent(h -> {
            if (h.getCopiaEnviadaEn() != null || h.getCopiaIntentos() >= 5) return;
            if (remitente == null || remitente.isBlank()) {
                h.setCopiaIntentos(h.getCopiaIntentos() + 1);
                repo.save(h);
                log.warn("SMTP sin configurar; copia pendiente hoja {}", h.getNumero());
                return;
            }
            try {
                SimpleMailMessage msg = new SimpleMailMessage();
                msg.setFrom(remitente);
                msg.setTo(h.getEmail());
                msg.setSubject("Libro de Reclamaciones - " + proveedor.actual().razonSocial() + " | " + h.getNumero());
                msg.setText(construirCuerpo(h));
                mailSender.send(msg);
                h.setCopiaEnviadaEn(LocalDateTime.now());
                repo.save(h);
                log.info("Copia enviada hoja {}", h.getNumero());
            } catch (MailException e) {
                h.setCopiaIntentos(h.getCopiaIntentos() + 1);
                repo.save(h);
                log.warn("Fallo SMTP copia hoja {} intento {}", h.getNumero(), h.getCopiaIntentos());
            }
        });
    }

    /** Síncrono por compatibilidad con AWS Lambda (evita congelación de hilos @Async). */
    public void enviarRespuesta(Long id) {
        repo.findById(id).ifPresent(h -> {
            if (h.getRespuesta() == null || h.getRespuestaEnviadaEn() != null || h.getRespuestaIntentos() >= 5) return;
            if (remitente == null || remitente.isBlank()) {
                h.setRespuestaIntentos(h.getRespuestaIntentos() + 1);
                repo.save(h);
                log.warn("SMTP sin configurar; respuesta pendiente hoja {}", h.getNumero());
                return;
            }
            try {
                SimpleMailMessage msg = new SimpleMailMessage();
                msg.setFrom(remitente);
                msg.setTo(h.getEmail());
                msg.setSubject("Respuesta a su " + h.getTipo() + " | " + h.getNumero() + " - " + proveedor.actual().razonSocial());
                msg.setText(construirRespuesta(h));
                mailSender.send(msg);
                h.setRespuestaEnviadaEn(LocalDateTime.now());
                repo.save(h);
                log.info("Respuesta enviada hoja {}", h.getNumero());
            } catch (MailException e) {
                h.setRespuestaIntentos(h.getRespuestaIntentos() + 1);
                repo.save(h);
                log.warn("Fallo SMTP respuesta hoja {} intento {}", h.getNumero(), h.getRespuestaIntentos());
            }
        });
    }

    private String construirCuerpo(HojaReclamacion h) {
        String fecha = h.getCreadoEn() != null ? h.getCreadoEn().format(FMT) : "";
        String vence = h.getVenceEn() != null ? h.getVenceEn().format(FMT) : "";
        return "LIBRO DE RECLAMACIONES VIRTUAL\n" +
               proveedor.actual().razonSocial() + " | RUC: " + proveedor.actual().ruc() + " | " + domicilio + "\n" +
               "=".repeat(60) + "\n\n" +
               "N° de Hoja: " + h.getNumero() + "\n" +
               "Fecha: " + fecha + "\n" +
               "Vence: " + vence + " (15 días hábiles)\n\n" +
               "DATOS DEL CONSUMIDOR\n" +
               "Nombre: " + h.getNombreCompleto() + "\n" +
               "Documento (" + h.getTipoDocumento() + "): " + h.getNumeroDocumento() + "\n" +
               "Domicilio: " + h.getDomicilio() + "\n" +
               "Teléfono: " + h.getTelefono() + "\n\n" +
               "BIEN CONTRATADO\n" +
               "Tipo: " + h.getBienTipo() + "\n" +
               "Descripción: " + h.getBienDescripcion() + "\n" +
               (h.getMontoReclamado() != null ? "Monto reclamado: S/ " + h.getMontoReclamado() + "\n" : "") +
               (h.getNumeroPedido() != null ? "N° Pedido: " + h.getNumeroPedido() + "\n" : "") + "\n" +
               "DETALLE DEL " + h.getTipo() + "\n" + h.getDetalle() + "\n\n" +
               "PEDIDO DEL CONSUMIDOR\n" + h.getPedidoConsumidor() + "\n\n" +
               "El proveedor dispone de 15 días hábiles para responder.\n" +
               "Conserve este correo como constancia.";
    }

    private String construirRespuesta(HojaReclamacion h) {
        return "RESPUESTA A SU " + h.getTipo() + "\n" +
               proveedor.actual().razonSocial() + " | RUC: " + proveedor.actual().ruc() + "\n" +
               "=".repeat(60) + "\n\n" +
               "N° de Hoja: " + h.getNumero() + "\n" +
               "Respondido el: " + (h.getRespondidoEn() != null ? h.getRespondidoEn().format(FMT) : "") + "\n\n" +
               "RESPUESTA DEL PROVEEDOR\n" + h.getRespuesta();
    }
}
