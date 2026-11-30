package com.sistema.polleria.orders.repository;

import com.sistema.polleria.orders.entity.Orden;
import com.sistema.polleria.orders.entity.OrdenEstado;
import com.sistema.polleria.orders.entity.OrdenTipo;
import jakarta.persistence.LockModeType;
import jakarta.persistence.QueryHint;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.QueryHints;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface OrdenRepository extends JpaRepository<Orden, Long> {

    /**
     * Los listados se devuelven como DTO y recorren `items` + `items.producto`. El grafo evita el
     * N+1 de ítems/productos y permite mapear fuera de la sesión (open-in-view=false) dentro de la
     * transacción de lectura del servicio.
     */
    @EntityGraph(attributePaths = {"items", "items.producto"})
    List<Orden> findByClienteIdOrderByCreadoEnDesc(Long clienteId);

    @EntityGraph(attributePaths = {"items", "items.producto"})
    List<Orden> findByTipoOrderByCreadoEnDesc(OrdenTipo tipo);

    @EntityGraph(attributePaths = {"items", "items.producto"})
    List<Orden> findByEstadoOrderByCreadoEnDesc(OrdenEstado estado);

    // Todos los pedidos ordenados por fecha descendente
    @EntityGraph(attributePaths = {"items", "items.producto"})
    List<Orden> findAllByOrderByCreadoEnDesc();

    // Pedidos activos (todo lo que no sea terminal: ENTREGADO, CANCELADO, PEDIDO_FANTASMA)
    @EntityGraph(attributePaths = {"items", "items.producto"})
    @Query("SELECT o FROM Orden o WHERE o.estado NOT IN ('ENTREGADO', 'CANCELADO', 'PEDIDO_FANTASMA') ORDER BY o.creadoEn ASC")
    List<Orden> findActivos();

    // Pedidos activos + completados en las últimas 24 horas (ventana móvil desde `:desde`).
    // El corte `:desde` se calcula en la JVM (zona horaria America/Lima) y no con CURRENT_DATE
    // de PostgreSQL para evitar desfases cuando la base de datos corre en UTC.
    @EntityGraph(attributePaths = {"items", "items.producto"})
    @Query("SELECT o FROM Orden o WHERE o.estado NOT IN ('ENTREGADO', 'CANCELADO', 'PEDIDO_FANTASMA') " +
           "OR (o.estado = 'ENTREGADO' AND COALESCE(o.actualizadoEn, o.creadoEn) >= :desde) " +
           "ORDER BY o.creadoEn DESC")
    List<Orden> findActivosYCompletadosDesde(@Param("desde") java.time.LocalDateTime desde);

    // Pedidos activos de cocina (los que cocina debe ver)
    @EntityGraph(attributePaths = {"items", "items.producto"})
    @Query("SELECT o FROM Orden o WHERE o.estado IN ('RECIBIDO', 'EN_PREPARACION', 'PREPARANDO') ORDER BY o.creadoEn ASC")
    List<Orden> findParaCocina();

    /**
     * S10: pedidos de delivery listos y todavía sin repartidor, del más viejo al más nuevo. Es la
     * lista que el repartidor ve para tomar un pedido; el reclamo después es atómico. Un pedido ya
     * tomado (con repartidorId positivo) deja de ofrecerse aunque siga en LISTO / LISTO_PARA_ENTREGAR.
     */
    @EntityGraph(attributePaths = {"items", "items.producto"})
    @Query("SELECT o FROM Orden o WHERE o.tipo = 'DELIVERY' AND o.estado IN ('LISTO', 'LISTO_PARA_ENTREGAR') " +
           "AND (o.repartidorId IS NULL OR o.repartidorId <= 0) ORDER BY o.creadoEn ASC")
    List<Orden> findDisponiblesParaEntrega();

    List<Orden> findByRepartidorIdAndEstado(Long repartidorId, OrdenEstado estado);

    List<Orden> findByMesaIdAndEstadoNotIn(Long mesaId, List<OrdenEstado> estados);

    /**
     * Una sola consulta para enriquecer todas las mesas del salón: reemplaza el N+1 de
     * `findByMesaIdAndEstadoNotIn` por mesa en `MesaService.listarTodas`.
     */
    List<Orden> findByMesaIdInAndEstadoNotIn(Collection<Long> mesaIds, List<OrdenEstado> estados);

    /**
     * Bloqueo pesimista para mutaciones idempotentes o acumulativas (servir, agregar ítems):
     * dos peticiones simultáneas se serializan y la segunda ve la marca/ítems de la primera.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT o FROM Orden o WHERE o.id = :id")
    Optional<Orden> buscarConBloqueo(@Param("id") Long id);

    // ─── Número de pedido por cliente ───────────────────────────────

    @Query("SELECT COALESCE(MAX(o.numeroCliente), 0) FROM Orden o WHERE o.clienteId = :clienteId")
    Integer maxNumeroPorCliente(@Param("clienteId") Long clienteId);

    // Invitados (sin cuenta): se numera por celular
    @Query("SELECT COALESCE(MAX(o.numeroCliente), 0) FROM Orden o " +
           "WHERE (o.clienteId IS NULL OR o.clienteId = 0) AND o.telefonoCliente IN :telefonos")
    Integer maxNumeroPorTelefono(@Param("telefonos") Collection<String> telefonos);

    List<Orden> findByNumeroClienteIsNullOrderByIdAsc();

    // ─── Seguimiento por celular ────────────────────────────────────

    boolean existsByTelefonoClienteIn(Collection<String> telefonos);

    List<Orden> findTop20ByTelefonoClienteInOrderByCreadoEnDesc(Collection<String> telefonos);

    // ─── Consultas para SLA y Expiración Automática (Schedulers) ───

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @QueryHints(@QueryHint(name = "jakarta.persistence.lock.timeout", value = "-2"))
    @Query("SELECT o FROM Orden o WHERE o.estado = 'PENDIENTE_CONFIRMACION' AND o.creadoEn <= :limite")
    List<Orden> findExpiradosConfirmacion(@Param("limite") java.time.LocalDateTime limite);

    /**
     * Unpaid orders past their payment window. An order whose capture is under review never expires
     * here; after a rejection the window is {@code plazoPagoHasta} instead of {@code creadoEn + 15'}.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @QueryHints(@QueryHint(name = "jakarta.persistence.lock.timeout", value = "-2"))
    @Query("SELECT o FROM Orden o WHERE o.estado = 'PENDIENTE_PAGO'"
            + " AND (o.comprobantePendiente IS NULL OR o.comprobantePendiente = false)"
            + " AND ((o.plazoPagoHasta IS NULL AND o.creadoEn <= :limite) OR o.plazoPagoHasta <= :ahora)")
    List<Orden> findExpiradosPago(@Param("limite") java.time.LocalDateTime limite,
                                  @Param("ahora") java.time.LocalDateTime ahora);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @QueryHints(@QueryHint(name = "jakarta.persistence.lock.timeout", value = "-2"))
    @Query("SELECT o FROM Orden o WHERE o.estado = 'EN_PUERTA' AND o.enPuertaAt <= :limite")
    List<Orden> findExpiradosEnPuerta(@Param("limite") java.time.LocalDateTime limite);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @QueryHints(@QueryHint(name = "jakarta.persistence.lock.timeout", value = "-2"))
    @Query("SELECT o FROM Orden o WHERE o.tipo = 'RECOJO' AND o.estado IN ('LISTO', 'LISTO_PARA_ENTREGAR') AND " +
           "(o.listoAt <= :limite OR (o.listoAt IS NULL AND o.actualizadoEn <= :limite))")
    List<Orden> findExpiradosRecojo(@Param("limite") java.time.LocalDateTime limite);
}
