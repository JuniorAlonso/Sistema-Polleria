package com.sistema.polleria.feedback.dto;

import com.sistema.polleria.feedback.entity.HojaReclamacion;
import lombok.Builder;
import lombok.Getter;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Getter @Builder
public class HojaResponse {

    private Long id;
    private String numero;
    private String tipo;
    private String nombreCompleto;
    private String tipoDocumento;
    private String numeroDocumento;
    private String domicilio;
    private String email;
    private String telefono;
    private String apoderado;
    private String bienTipo;
    private String bienDescripcion;
    private BigDecimal montoReclamado;
    private String numeroPedido;
    private String detalle;
    private String pedidoConsumidor;
    private String estado;
    private LocalDateTime creadoEn;
    private LocalDateTime venceEn;
    private LocalDateTime copiaEnviadaEn;
    private int copiaIntentos;
    private String respuesta;
    private LocalDateTime respondidoEn;
    private String respondidoPor;
    private LocalDateTime respuestaEnviadaEn;
    private int respuestaIntentos;

    public static HojaResponse publica(HojaReclamacion h) {
        return HojaResponse.builder()
                .numero(h.getNumero())
                .creadoEn(h.getCreadoEn())
                .venceEn(h.getVenceEn())
                .email(h.getEmail())
                .build();
    }

    public static HojaResponse admin(HojaReclamacion h) {
        return HojaResponse.builder()
                .id(h.getId())
                .numero(h.getNumero())
                .tipo(h.getTipo())
                .nombreCompleto(h.getNombreCompleto())
                .tipoDocumento(h.getTipoDocumento())
                .numeroDocumento(h.getNumeroDocumento())
                .domicilio(h.getDomicilio())
                .email(h.getEmail())
                .telefono(h.getTelefono())
                .apoderado(h.getApoderado())
                .bienTipo(h.getBienTipo())
                .bienDescripcion(h.getBienDescripcion())
                .montoReclamado(h.getMontoReclamado())
                .numeroPedido(h.getNumeroPedido())
                .detalle(h.getDetalle())
                .pedidoConsumidor(h.getPedidoConsumidor())
                .estado(h.getEstado())
                .creadoEn(h.getCreadoEn())
                .venceEn(h.getVenceEn())
                .copiaEnviadaEn(h.getCopiaEnviadaEn())
                .copiaIntentos(h.getCopiaIntentos())
                .respuesta(h.getRespuesta())
                .respondidoEn(h.getRespondidoEn())
                .respondidoPor(h.getRespondidoPor())
                .respuestaEnviadaEn(h.getRespuestaEnviadaEn())
                .respuestaIntentos(h.getRespuestaIntentos())
                .build();
    }
}
