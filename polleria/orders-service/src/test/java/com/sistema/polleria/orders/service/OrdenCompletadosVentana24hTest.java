package com.sistema.polleria.orders.service;

import com.sistema.polleria.orders.dto.OrdenResponse;
import com.sistema.polleria.orders.entity.Orden;
import com.sistema.polleria.orders.entity.OrdenEstado;
import com.sistema.polleria.orders.entity.OrdenTipo;
import com.sistema.polleria.orders.repository.OrdenRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Verifica que el listado operativo de órdenes consulte los pedidos completados usando una ventana
 * móvil de 24 horas en la zona horaria del servicio (America/Lima), sin depender de CURRENT_DATE
 * de PostgreSQL (que en UTC provoca desfase a partir de las 19:00 hora Perú).
 */
@ExtendWith(MockitoExtension.class)
class OrdenCompletadosVentana24hTest {

    private static final ZoneId LIMA = ZoneId.of("America/Lima");

    @Mock private OrdenRepository ordenRepository;
    @Mock private ProductoService productoService;
    @Mock private MesaService mesaService;
    @Mock private NotificationService notificationService;
    @Mock private SalonEventPublisher salonEventPublisher;
    @Mock private NumeroPedidoService numeroPedidoService;
    @Mock private SancionDispatcherService sancionDispatcherService;

    @InjectMocks
    private OrdenService ordenService;

    @BeforeEach
    void configurarRelojEnHorarioDesfasadoConUtc() {
        // 2026-11-29 19:46 hora Lima = 2026-11-30 00:46 UTC (ya es "mañana" en Postgres UTC)
        Instant instante = LocalDateTime.of(2026, 11, 29, 19, 46, 0).atZone(LIMA).toInstant();
        ordenService.setClock(Clock.fixed(instante, LIMA));
    }

    @Test
    void consultaActivosYCompletadosConCorteExactoDe24HorasEnHoraLima() {
        Orden entregada = Orden.builder()
                .id(42L)
                .tipo(OrdenTipo.DELIVERY)
                .estado(OrdenEstado.ENTREGADO)
                .total(new BigDecimal("58.00"))
                .creadoEn(LocalDateTime.of(2026, 11, 29, 19, 10, 0))
                .actualizadoEn(LocalDateTime.of(2026, 11, 29, 19, 40, 0))
                .build();

        when(ordenRepository.findActivosYCompletadosDesde(any())).thenReturn(List.of(entregada));

        List<OrdenResponse> resultado = ordenService.listarActivosYCompletadosUltimas24Horas();

        ArgumentCaptor<LocalDateTime> captor = ArgumentCaptor.forClass(LocalDateTime.class);
        verify(ordenRepository).findActivosYCompletadosDesde(captor.capture());

        assertEquals(LocalDateTime.of(2026, 11, 28, 19, 46, 0), captor.getValue(),
                "el corte debe ser exactamente 24 horas antes del reloj del servicio (hora Lima)");
        assertEquals(1, resultado.size());
        assertEquals(42L, resultado.get(0).getId());
        assertEquals(OrdenEstado.ENTREGADO, resultado.get(0).getEstado());
    }
}
