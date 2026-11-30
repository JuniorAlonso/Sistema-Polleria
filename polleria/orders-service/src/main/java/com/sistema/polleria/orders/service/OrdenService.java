package com.sistema.polleria.orders.service;

import com.sistema.polleria.orders.dto.ActualizarEstadoRequest;
import com.sistema.polleria.orders.dto.CrearOrdenRequest;
import com.sistema.polleria.orders.dto.MesaResponse;
import com.sistema.polleria.orders.dto.OrdenItemRequest;
import com.sistema.polleria.orders.dto.OrdenResponse;
import com.sistema.polleria.orders.entity.*;
import com.sistema.polleria.orders.exception.ConflictoDeEstadoException;
import com.sistema.polleria.orders.repository.OrdenRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.LocalDateTime;
import java.util.List;
import java.util.NoSuchElementException;

@Slf4j
@Service
@RequiredArgsConstructor
public class OrdenService {

    private final OrdenRepository ordenRepository;
    private final ProductoService productoService;
    private final MesaService mesaService;
    private final NotificationService notificationService;
    private final SalonEventPublisher salonEventPublisher;
    private final NumeroPedidoService numeroPedidoService;
    private final SancionDispatcherService sancionDispatcherService;

    @Autowired(required = false)
    private PagosConsultaClient pagosConsultaClient;

    private java.time.Clock clock = java.time.Clock.systemDefaultZone();

    void setClock(java.time.Clock clock) {
        this.clock = clock != null ? clock : java.time.Clock.systemDefaultZone();
    }

    private static final List<OrdenEstado> ESTADOS_INICIALES_PERMITIDOS = List.of(
            OrdenEstado.RECIBIDO,
            OrdenEstado.PENDIENTE_PAGO,
            OrdenEstado.PENDIENTE_CONFIRMACION);

    private static final List<OrdenEstado> ESTADOS_TERMINALES = List.of(
            OrdenEstado.ENTREGADO,
            OrdenEstado.CANCELADO,
            OrdenEstado.PEDIDO_FANTASMA);

    /**
     * Trusted creation (staff, internal callers): equivalent to
     * {@code checkoutPublico = false}.
     */
    @Transactional
    public OrdenResponse crear(CrearOrdenRequest request, Long usuarioId) {
        return crear(request, usuarioId, false);
    }

    /**
     * @param checkoutPublico true when the caller is neither staff nor an internal
     *                        service. A public
     *                        DELIVERY/RECOJO order cannot open in RECIBIDO: without
     *                        an explicit state
     *                        it waits for its payment (PENDIENTE_PAGO), so an
     *                        abandoned payment
     *                        expires and the kitchen never sees it before it is
     *                        paid.
     */
    @Transactional
    public OrdenResponse crear(CrearOrdenRequest request, Long usuarioId, boolean checkoutPublico) {
        validarRequest(request);
        OrdenEstado estadoInicial = resolverEstadoInicial(request, checkoutPublico);

        // Validación de sanciones en backend para ContraPago (Anti-Bypass de cliente)
        if (request.getEstadoInicial() == OrdenEstado.PENDIENTE_CONFIRMACION) {
            if (sancionDispatcherService != null && sancionDispatcherService.tieneSancionActiva(
                    request.getTelefonoCliente(), null, request.getIpOrigen())) {
                throw new ConflictoDeEstadoException(
                        "El cliente con teléfono " + request.getTelefonoCliente()
                                + " registra una sanción por Pedido Fantasma y no puede elegir ContraPago en efectivo.");
            }
        }

        CanalOrigen canalOrigen = resolverCanalOrigen(request);
        // D2.2: la venta en mostrador (RECOJO creado por personal con
        // canalOrigen=SALON) se guarda con
        // clienteId=0L para que no quede asociada a la cuenta del cajero.
        Long clienteId = (!checkoutPublico && request.getTipo() == OrdenTipo.RECOJO && canalOrigen == CanalOrigen.SALON)
                ? 0L
                : usuarioId;

        Orden orden = Orden.builder()
                .tipo(request.getTipo())
                .canalOrigen(canalOrigen)
                .estado(estadoInicial)
                .clienteId(clienteId)
                // En salón el usuario autenticado es el mozo que toma la comanda: se registra
                // también en mozoId para que la ventana del mozo y el admin lo muestren.
                .mozoId(usuarioId != null && usuarioId > 0 && request.getTipo() == OrdenTipo.SALON
                        ? usuarioId
                        : null)
                .direccionEntrega(request.getDireccionEntrega())
                .referencia(request.getReferencia())
                .nombreCliente(request.getNombreCliente())
                .telefonoCliente(request.getTelefonoCliente())
                .observaciones(request.getObservaciones())
                .montoPagaCon(request.getMontoPagaCon())
                .ipOrigen(request.getIpOrigen())
                .requiereCobroEfectivo(Boolean.TRUE.equals(request.getRequiereCobroEfectivo())
                        || request.getEstadoInicial() == OrdenEstado.PENDIENTE_CONFIRMACION)
                .build();

        if (request.getTipo() == OrdenTipo.SALON && request.getMesaId() != null) {
            // Bloqueo pesimista: sin él, dos mozos podían abrir una comanda en la misma
            // mesa
            // a la vez porque ambos veían la mesa sin comanda activa.
            Mesa mesa = mesaService.buscarOFallarConBloqueo(request.getMesaId());
            if (!Boolean.TRUE.equals(mesa.getActivo())) {
                throw new ConflictoDeEstadoException(
                        "La mesa " + mesa.getNumero() + " está dada de baja y no puede recibir comandas. "
                                + "Reactívala en el panel para volver a usarla.");
            }
            // Una mesa en limpieza no está operativa: primero se termina la limpieza.
            if (mesa.getEstado() == MesaEstado.EN_LIMPIEZA) {
                throw new ConflictoDeEstadoException(
                        "La mesa " + mesa.getNumero() + " está en limpieza. "
                                + "Terminá la limpieza antes de abrir una comanda.");
            }
            List<Orden> comandasActivas = ordenRepository.findByMesaIdAndEstadoNotIn(mesa.getId(), ESTADOS_TERMINALES);
            if (!comandasActivas.isEmpty()) {
                throw new ConflictoDeEstadoException(
                        "La mesa " + mesa.getNumero() + " ya tiene una comanda activa. "
                                + "Agrega los productos a esa comanda en lugar de abrir una nueva.");
            }
            orden.setMesa(mesa);
            mesa.setEstado(MesaEstado.OCUPADA);
        }

        // Construir items (bloqueando los platos en orden de id para no provocar
        // deadlocks).
        // Los ítems de la comanda inicial corresponden a la ronda 1 (D1.5).
        bloquearProductos(request.getItems().stream().map(OrdenItemRequest::getProductoId).toList());
        List<OrdenItem> items = request.getItems().stream()
                .map(itemReq -> construirItem(orden, itemReq, 1))
                .toList();

        orden.getItems().addAll(items);
        orden.recalcularTotal();
        // ContraPago: the courier/cashier must be able to give change. An amount below
        // the total
        // (delivery fee included) would leave the order unpayable at the door.
        if (estadoInicial == OrdenEstado.PENDIENTE_CONFIRMACION && orden.getMontoPagaCon() != null
                && orden.getMontoPagaCon().compareTo(orden.getTotal()) < 0) {
            throw new IllegalArgumentException("El monto con el que pagas (S/ "
                    + soles(orden.getMontoPagaCon()) + ") no cubre el total del pedido (S/ "
                    + soles(orden.getTotal()) + ")");
        }
        if (orden.getMontoPagaCon() != null && orden.getMontoPagaCon().compareTo(orden.getTotal()) > 0) {
            orden.setVueltoEstimado(orden.getMontoPagaCon().subtract(orden.getTotal()));
        }
        numeroPedidoService.asignar(orden);

        ordenRepository.save(orden);
        ordenRepository.flush();
        log.info("Orden #{} creada — tipo: {}, total: S/.{}, N.° {} del cliente",
                orden.getId(), orden.getTipo(), orden.getTotal(), orden.getNumeroCliente());
        OrdenResponse respuesta = OrdenResponse.from(orden);
        MesaResponse mesaActualizada = orden.getMesa() != null ? mesaService.mapearMesaConOrdenActiva(orden.getMesa())
                : null;
        ejecutarTrasCommit(() -> {
            salonEventPublisher.notificarNuevaComanda(orden);
            if (mesaActualizada != null) {
                salonEventPublisher.notificarMesaActualizada(mesaActualizada);
            }
        });
        return respuesta;
    }

    /**
     * Segunda ronda sobre una comanda de salón: los platos nuevos se suman a la
     * MISMA orden
     * (no se abre otra comanda para la mesa), se recalcula el total y se vuelve a
     * publicar el
     * evento de cocina. Una comanda {@code LISTO} regresa a {@code EN_PREPARACION}
     * porque la
     * ronda nueva tiene que pasar por cocina.
     */
    @Transactional
    public OrdenResponse agregarItems(Long id, List<OrdenItemRequest> itemsReq, Long usuarioId) {
        Orden orden = buscarOFallarConBloqueo(id);

        if (orden.getTipo() != OrdenTipo.SALON) {
            throw new IllegalArgumentException(
                    "Solo las comandas de salón aceptan productos adicionales; el pedido #" + id
                            + " es de tipo " + orden.getTipo() + ".");
        }

        if (ESTADOS_TERMINALES.contains(orden.getEstado())) {
            throw new ConflictoDeEstadoException(
                    "La comanda #" + id + " ya está " + orden.getEstado()
                            + " y no admite productos nuevos.");
        }

        if (pagosConsultaClient != null && pagosConsultaClient.tienePagoAprobado(id)) {
            throw new ConflictoDeEstadoException(
                    "No se pueden agregar platos a la comanda #" + id + " porque ya tiene un pago aprobado.");
        }

        int siguienteRonda = calcularSiguienteRonda(orden);
        bloquearProductos(itemsReq.stream().map(OrdenItemRequest::getProductoId).toList());
        List<OrdenItem> nuevos = itemsReq.stream()
                .map(itemReq -> construirItem(orden, itemReq, siguienteRonda))
                .toList();

        orden.getItems().addAll(nuevos);
        orden.recalcularTotal();
        orden.setServidoEn(null);
        orden.setServidoPor(null);

        if (orden.getEstado().esListo()) {
            orden.setEstado(OrdenEstado.EN_PREPARACION);
        }

        if (orden.getMesa() != null && orden.getMesa().getEstado() == MesaEstado.POR_COBRAR) {
            orden.getMesa().setEstado(MesaEstado.OCUPADA);
        }

        ordenRepository.save(orden);
        ordenRepository.flush();
        log.info("Comanda #{} ampliada con {} ítem(s) en ronda {} por usuario {} — nuevo total: S/.{}",
                id, nuevos.size(), siguienteRonda, usuarioId, orden.getTotal());
        OrdenResponse respuesta = OrdenResponse.from(orden);
        MesaResponse mesaActualizada = orden.getMesa() != null ? mesaService.mapearMesaConOrdenActiva(orden.getMesa())
                : null;
        ejecutarTrasCommit(() -> {
            salonEventPublisher.notificarNuevaComanda(orden);
            if (mesaActualizada != null) {
                salonEventPublisher.notificarMesaActualizada(mesaActualizada);
            }
        });
        return respuesta;
    }

    /**
     * D1.8: quita un producto individual de una comanda de salón.
     * <ul>
     * <li>{@code MOZO}: solo cuando la orden está en
     * {@link OrdenEstado#RECIBIDO}.</li>
     * <li>{@code ADMIN}: en cualquier estado activo (no terminal).</li>
     * <li>No permite dejar la comanda sin productos (409).</li>
     * <li>Repone stock únicamente si la orden sigue sin cocinarse
     * ({@code RECIBIDO}).</li>
     * </ul>
     */
    @Transactional
    public OrdenResponse eliminarItem(Long id, Long itemId, Long usuarioId, boolean esAdmin) {
        Orden orden = buscarOFallarConBloqueo(id);

        if (orden.getTipo() != OrdenTipo.SALON) {
            throw new IllegalArgumentException(
                    "Solo las comandas de salón permiten quitar productos individuales; el pedido #" + id
                            + " es de tipo " + orden.getTipo() + ".");
        }

        if (ESTADOS_TERMINALES.contains(orden.getEstado())) {
            throw new ConflictoDeEstadoException(
                    "La comanda #" + id + " ya está " + orden.getEstado()
                            + " y no permite quitar productos.");
        }

        if (!esAdmin && orden.getEstado() != OrdenEstado.RECIBIDO) {
            throw new org.springframework.security.access.AccessDeniedException(
                    "El mozo solo puede quitar productos mientras la comanda está en estado RECIBIDO (estado actual: "
                            + orden.getEstado() + ").");
        }

        OrdenItem itemAEliminar = orden.getItems().stream()
                .filter(i -> java.util.Objects.equals(i.getId(), itemId))
                .findFirst()
                .orElseThrow(() -> new NoSuchElementException(
                        "El ítem #" + itemId + " no existe en la comanda #" + id + "."));

        if (orden.getItems().size() <= 1) {
            throw new ConflictoDeEstadoException(
                    "No se puede dejar una comanda sin productos. Para anular la comanda completa debe cancelarse.");
        }

        if (orden.getEstado() == OrdenEstado.RECIBIDO) {
            devolverStockItem(itemAEliminar);
        }

        String nombreProducto = itemAEliminar.getProducto() != null
                ? itemAEliminar.getProducto().getNombre()
                : ("producto #" + itemId);
        String notaEliminacion = "Ítem quitado: " + itemAEliminar.getCantidad() + "x " + nombreProducto;
        String obsActual = orden.getObservaciones();
        String nuevaObs = (obsActual == null || obsActual.isBlank())
                ? notaEliminacion
                : obsActual + " | " + notaEliminacion;
        if (nuevaObs.length() > 500) {
            nuevaObs = nuevaObs.substring(0, 500);
        }
        orden.setObservaciones(nuevaObs);

        orden.getItems().remove(itemAEliminar);
        orden.recalcularTotal();

        ordenRepository.save(orden);
        ordenRepository.flush();
        log.info("Comanda #{}: ítem #{} ({}) eliminado por usuario {} (admin={}) — nuevo total: S/.{}",
                id, itemId, notaEliminacion, usuarioId, esAdmin, orden.getTotal());
        OrdenResponse respuesta = OrdenResponse.from(orden);
        MesaResponse mesaActualizada = orden.getMesa() != null ? mesaService.mapearMesaConOrdenActiva(orden.getMesa())
                : null;
        ejecutarTrasCommit(() -> {
            salonEventPublisher.notificarNuevaComanda(orden);
            if (mesaActualizada != null) {
                salonEventPublisher.notificarMesaActualizada(mesaActualizada);
            }
        });
        return respuesta;
    }

    /**
     * D1.5: calcula la siguiente ronda disponible sobre una comanda existente (max
     * + 1).
     * Los ítems legados con {@code ronda == null} se interpretan como ronda 1.
     */
    private int calcularSiguienteRonda(Orden orden) {
        if (orden.getItems() == null || orden.getItems().isEmpty()) {
            return 1;
        }
        int maxRonda = orden.getItems().stream()
                .mapToInt(item -> item.getRonda() != null && item.getRonda() >= 1 ? item.getRonda() : 1)
                .max()
                .orElse(1);
        return maxRonda + 1;
    }

    /**
     * Resuelve el canal del pedido (S1, decisión de L5). Si el request lo trae
     * explícito se
     * respeta; si no, se deriva del tipo: {@code SALON} para las comandas de salón
     * y {@code WEB}
     * para todo lo demás. Ese default es lo que mantiene compatible al checkout web
     * actual, que
     * no manda el campo, y quien toma pedidos por WhatsApp manda {@code WHATSAPP}
     * explícito.
     */
    private CanalOrigen resolverCanalOrigen(CrearOrdenRequest request) {
        if (request.getCanalOrigen() != null) {
            return request.getCanalOrigen();
        }
        return request.getTipo() == OrdenTipo.SALON ? CanalOrigen.SALON : CanalOrigen.WEB;
    }

    private OrdenEstado resolverEstadoInicial(CrearOrdenRequest request, boolean checkoutPublico) {
        OrdenEstado pedido = request.getEstadoInicial();
        if (!checkoutPublico) {
            return pedido != null ? pedido : OrdenEstado.RECIBIDO;
        }
        if (request.getTipo() == OrdenTipo.SALON) {
            throw new org.springframework.security.access.AccessDeniedException(
                    "La comanda de salón la toma el personal de la pollería (mozo o administrador).");
        }
        if (pedido == OrdenEstado.RECIBIDO) {
            throw new IllegalArgumentException("El checkout público no puede abrir un pedido en RECIBIDO: "
                    + "use PENDIENTE_PAGO o PENDIENTE_CONFIRMACION");
        }
        if (pedido == null && (request.getTipo() == OrdenTipo.DELIVERY || request.getTipo() == OrdenTipo.RECOJO)) {
            return OrdenEstado.PENDIENTE_PAGO;
        }
        return pedido != null ? pedido : OrdenEstado.RECIBIDO;
    }

    private static String soles(java.math.BigDecimal monto) {
        return monto.setScale(2, java.math.RoundingMode.HALF_UP).toPlainString();
    }

    /**
     * Ítem de comanda validando que el producto exista, esté disponible y tenga
     * stock. El stock se
     * descuenta aquí mismo, dentro de la transacción del pedido: si otro ítem
     * falla, se revierte.
     */
    private OrdenItem construirItem(Orden orden, OrdenItemRequest itemReq, int ronda) {
        Producto producto = productoService.buscarConBloqueo(itemReq.getProductoId());
        if (!producto.isDisponible()) {
            throw new IllegalArgumentException("El producto '" + producto.getNombre() + "' está agotado");
        }
        descontarStock(producto, itemReq.getCantidad());
        return OrdenItem.builder()
                .orden(orden)
                .producto(producto)
                .cantidad(itemReq.getCantidad())
                .precioUnitario(producto.getPrecio())
                .subtotal(producto.getPrecio().multiply(java.math.BigDecimal.valueOf(itemReq.getCantidad())))
                .notas(itemReq.getNotas())
                .ronda(ronda)
                .build();
    }

    private void descontarStock(Producto producto, int cantidad) {
        Integer stock = producto.getStock();
        if (stock == null) {
            return;
        }
        if (cantidad > stock) {
            throw new IllegalArgumentException(stock == 0
                    ? "El producto '" + producto.getNombre() + "' está agotado"
                    : "No hay stock suficiente de '" + producto.getNombre() + "': pediste " + cantidad
                            + " y solo quedan " + stock + ".");
        }
        producto.setStock(stock - cantidad);
        if (producto.getStock() == 0) {
            producto.setDisponible(false);
        }
    }

    /**
     * Un pedido cancelado antes de que cocina lo empiece devuelve sus unidades al
     * stock. Solo
     * reactiva el plato que se había agotado por stock: uno que el admin desactivó
     * a mano sigue
     * desactivado.
     */
    private void devolverStock(Orden orden) {
        bloquearProductos(orden.getItems().stream().map(i -> i.getProducto().getId()).toList());
        for (OrdenItem item : orden.getItems()) {
            devolverStockItem(item);
        }
    }

    private void devolverStockItem(OrdenItem item) {
        if (item.getProducto() == null || item.getProducto().getId() == null) {
            return;
        }
        Producto producto = productoService.buscarConBloqueo(item.getProducto().getId());
        Integer stock = producto.getStock();
        if (stock != null) {
            producto.setStock(stock + item.getCantidad());
            if (stock == 0) {
                producto.setDisponible(true);
            }
        }
    }

    /**
     * Toma el bloqueo de cada plato en orden ascendente de id antes de tocar su
     * stock. Sin esto,
     * dos pedidos con los mismos platos en distinto orden ([A, B] y [B, A]) pueden
     * bloquearse
     * mutuamente y Postgres aborta uno de ellos (deadlock).
     */
    private void bloquearProductos(List<Long> productoIds) {
        productoIds.stream().filter(java.util.Objects::nonNull).distinct().sorted()
                .forEach(productoService::buscarConBloqueo);
    }

    // Transaccional a propósito: `Orden.items` es LAZY y OrdenResponse lo recorre.
    // Fuera de una
    // transacción esto revienta con LazyInitializationException en cuanto el
    // despliegue apaga
    // spring.jpa.open-in-view (el perfil de pruebas ya lo hace).
    @Transactional(readOnly = true)
    public OrdenResponse obtener(Long id) {
        return OrdenResponse.from(buscarOFallar(id));
    }

    @Transactional(readOnly = true)
    public List<OrdenResponse> listarActivos() {
        return ordenRepository.findActivos().stream().map(OrdenResponse::from).toList();
    }

    /** Ventana móvil de visibilidad de pedidos completados en el tablero operativo. */
    static final long HORAS_COMPLETADOS_VISIBLES = 24;

    @Transactional(readOnly = true)
    public List<OrdenResponse> listarActivosYCompletadosUltimas24Horas() {
        LocalDateTime desde = LocalDateTime.now(clock).minusHours(HORAS_COMPLETADOS_VISIBLES);
        return ordenRepository.findActivosYCompletadosDesde(desde).stream().map(OrdenResponse::from).toList();
    }

    @Transactional(readOnly = true)
    public List<OrdenResponse> listarTodos() {
        return ordenRepository.findAllByOrderByCreadoEnDesc().stream().map(OrdenResponse::from).toList();
    }

    @Transactional(readOnly = true)
    public List<OrdenResponse> listarParaCocina() {
        return ordenRepository.findParaCocina().stream().map(OrdenResponse::from).toList();
    }

    /**
     * S10: pedidos de delivery listos que todavía no tomó ningún repartidor, del
     * más viejo al más
     * nuevo. Un pedido ya tomado no aparece aunque siga en LISTO.
     */
    @Transactional(readOnly = true)
    public List<OrdenResponse> listarDisponiblesParaEntrega() {
        return ordenRepository.findDisponiblesParaEntrega().stream().map(OrdenResponse::from).toList();
    }

    @Transactional(readOnly = true)
    public List<OrdenResponse> listarPorCliente(Long clienteId) {
        return ordenRepository.findByClienteIdOrderByCreadoEnDesc(clienteId)
                .stream().map(OrdenResponse::from).toList();
    }

    @Transactional(readOnly = true)
    public List<OrdenResponse> listarPorEstado(OrdenEstado estado) {
        return ordenRepository.findByEstadoOrderByCreadoEnDesc(estado)
                .stream().map(OrdenResponse::from).toList();
    }

    /**
     * Ruta de confianza: la usan el scheduler y los métodos internos de este
     * servicio, que ya
     * validaron sus propias precondiciones. Equivale a
     * {@code llamadaInterna = true}.
     */
    @Transactional
    public OrdenResponse actualizarEstado(Long id, ActualizarEstadoRequest request, Long usuarioId) {
        return actualizarEstado(id, request, usuarioId, true);
    }

    /**
     * @param llamadaInterna true si la llamada es de confianza (clave interna de
     *                       otro microservicio,
     *                       scheduler o método interno); false para el PATCH
     *                       genérico del personal,
     *                       que no puede saltarse el pago, la llamada de
     *                       confirmación ni el cobro.
     */
    @Transactional
    public OrdenResponse actualizarEstado(Long id, ActualizarEstadoRequest request, Long usuarioId,
            boolean llamadaInterna) {
        Orden orden = buscarOFallarConBloqueo(id);
        validarMesaPorCobrarEnSalon(orden, request.getEstado());
        validarTransicionEstado(orden.getEstado(), request.getEstado(), orden.getTipo());
        if (!llamadaInterna) {
            validarCompuertasDeNegocio(orden, request.getEstado());
        }
        validarTicketDeRecojo(orden, request);

        if (orden.getEstado() == request.getEstado()) {
            log.info("Orden #{} ya se encuentra en {}: transición idempotente sin efectos secundarios (usuario: {})",
                    id, request.getEstado(), usuarioId);
            return OrdenResponse.from(orden);
        }

        boolean esDelivery = orden.getTipo() == OrdenTipo.DELIVERY;
        if (request.getEstado() == OrdenEstado.EN_CAMINO) {
            if (!esDelivery) {
                throw new IllegalArgumentException("Solo un pedido de delivery puede pasar a EN_CAMINO.");
            }
            Long repartidor = request.getRepartidorId() != null
                    ? request.getRepartidorId()
                    : orden.getRepartidorId();
            if (repartidor == null || repartidor <= 0) {
                throw new IllegalArgumentException(
                        "Asigná un motorizado antes de pasar el pedido a EN_CAMINO.");
            }
            orden.setRepartidorId(repartidor);
        } else if (esDelivery && request.getRepartidorId() != null) {
            orden.setRepartidorId(request.getRepartidorId());
        }

        if (request.getEstado() == OrdenEstado.EN_PUERTA && orden.getEnPuertaAt() == null) {
            orden.setEnPuertaAt(LocalDateTime.now());
        }

        if (request.getEstado().esListo() && orden.getListoAt() == null) {
            orden.setListoAt(LocalDateTime.now());
        }

        if (request.getEstado() == OrdenEstado.PEDIDO_FANTASMA && orden.getMotivoFantasma() == null) {
            orden.setMotivoFantasma(orden.getTipo() == OrdenTipo.DELIVERY ? "NO_ENTREGADO" : "ABANDONADO");
        }

        boolean devolverStock = request.getEstado() == OrdenEstado.CANCELADO
                && ESTADOS_SIN_COCINAR.contains(orden.getEstado());
        orden.setEstado(request.getEstado());
        if (devolverStock) {
            devolverStock(orden);
        }

        // Liberar mesa cuando la orden termina en salón
        if (orden.getMesa() != null &&
                (request.getEstado() == OrdenEstado.ENTREGADO || request.getEstado() == OrdenEstado.CANCELADO
                        || request.getEstado() == OrdenEstado.PEDIDO_FANTASMA)) {
            orden.getMesa().setEstado(MesaEstado.LIBRE);
        }

        ordenRepository.save(orden);
        log.info("Orden #{} → {} (usuario: {})", id, request.getEstado(), usuarioId);

        OrdenResponse respuesta = OrdenResponse.from(orden);
        MesaResponse mesaActualizada = orden.getMesa() != null ? mesaService.mapearMesaConOrdenActiva(orden.getMesa())
                : null;
        OrdenEstado estadoNuevo = request.getEstado();
        boolean esFantasma = estadoNuevo == OrdenEstado.PEDIDO_FANTASMA;
        // D2.7: solo se sanciona el abandono si requiereCobroEfectivo=true (no se
        // penaliza prepago ni mostrador).
        boolean sancionarFantasma = esFantasma && Boolean.TRUE.equals(orden.getRequiereCobroEfectivo());
        boolean esListo = estadoNuevo.esListo();
        String motivoFantasma = orden.getMotivoFantasma();
        ejecutarTrasCommit(() -> {
            notificationService.notificarCambioEstado(orden, estadoNuevo);
            if (sancionarFantasma && sancionDispatcherService != null) {
                sancionDispatcherService.registrarSancionPorPedidoFantasma(orden, motivoFantasma);
            }
            if (esListo) {
                salonEventPublisher.notificarPedidoListo(orden);
            }
            if (mesaActualizada != null) {
                salonEventPublisher.notificarMesaActualizada(mesaActualizada);
            }
        });

        return respuesta;
    }

    /**
     * Active (non-terminal) orders of a phone, newest first, whatever format it was
     * stored in. The
     * WhatsApp bot uses it so a customer who lost the ticket message can get it
     * back.
     */
    @Transactional(readOnly = true)
    public List<OrdenResponse> listarActivosPorTelefono(String telefono) {
        List<String> variantes = com.sistema.polleria.orders.util.TelefonoUtil.variantes(telefono);
        if (variantes.isEmpty()) {
            throw new IllegalArgumentException("El celular no es válido: debe ser un celular peruano de 9 dígitos.");
        }
        return ordenRepository.findTop20ByTelefonoClienteInOrderByCreadoEnDesc(variantes).stream()
                .filter(o -> !ESTADOS_TERMINALES.contains(o.getEstado()))
                .map(OrdenResponse::from)
                .toList();
    }

    /**
     * Minutes the customer gets to resend a capture after the cashier rejects one.
     */
    static final long MINUTOS_REENVIO_COMPROBANTE = 15;

    /**
     * payments-service reports the Yape/Plin capture of an unpaid order.
     * {@code recibido=true}
     * stops the expiry clock while the cashier reviews it; {@code false} (rejected)
     * restarts it with
     * a fresh window to resend. An order that is no longer PENDIENTE_PAGO is left
     * untouched.
     */
    @Transactional
    public void registrarEstadoComprobante(Long id, boolean recibido) {
        Orden orden = buscarOFallarConBloqueo(id);
        if (orden.getEstado() != OrdenEstado.PENDIENTE_PAGO) {
            log.info("Captura de la orden #{} ignorada: estado {}", id, orden.getEstado());
            return;
        }
        orden.setComprobantePendiente(recibido);
        if (!recibido) {
            orden.setPlazoPagoHasta(LocalDateTime.now().plusMinutes(MINUTOS_REENVIO_COMPROBANTE));
        }
        ordenRepository.save(orden);
        log.info("Orden #{}: captura {}", id,
                recibido ? "en revisión" : "rechazada, nuevo plazo " + orden.getPlazoPagoHasta());
    }

    /**
     * States where nothing was cooked yet: cancelling returns the units to stock.
     */
    private static final List<OrdenEstado> ESTADOS_SIN_COCINAR = List.of(
            OrdenEstado.RECIBIDO,
            OrdenEstado.PENDIENTE_PAGO,
            OrdenEstado.PENDIENTE_CONFIRMACION);

    /**
     * States from which the customer (guest or owner) may still cancel on their
     * own. Not RECIBIDO:
     * there the order is already paid or confirmed by phone and waits in the
     * kitchen queue, so a
     * cancellation goes through the restaurant.
     */
    private static final List<OrdenEstado> ESTADOS_CANCELABLES_POR_CLIENTE = List.of(
            OrdenEstado.PENDIENTE_PAGO,
            OrdenEstado.PENDIENTE_CONFIRMACION);

    /**
     * Cancellation requested by the customer (guest tracking access or the
     * authenticated owner).
     * The state machine runs first, so a delivered or on-the-way order still
     * answers 400; an order
     * the kitchen already started answers 409. Cancelling an already CANCELADO
     * order stays a no-op.
     */
    @Transactional
    public OrdenResponse cancelarComoCliente(Long id, Long usuarioId) {
        Orden orden = buscarOFallarConBloqueo(id);
        if (orden.getEstado() != OrdenEstado.CANCELADO) {
            validarTransicionEstado(orden.getEstado(), OrdenEstado.CANCELADO, orden.getTipo());
            if (!ESTADOS_CANCELABLES_POR_CLIENTE.contains(orden.getEstado())) {
                throw new ConflictoDeEstadoException(
                        "El pedido #" + id + " ya está " + orden.getEstado()
                                + " y no puede cancelarse; comunícate con la pollería.");
            }
        }
        ActualizarEstadoRequest req = new ActualizarEstadoRequest();
        req.setEstado(OrdenEstado.CANCELADO);
        return actualizarEstado(id, req, usuarioId);
    }

    /**
     * D1.2: una comanda de salón solo puede marcarse como ENTREGADO cuando su mesa
     * está en
     * POR_COBRAR. Evita cerrar comandas en salón sin haber pasado por la solicitud
     * de cobro.
     */
    private void validarMesaPorCobrarEnSalon(Orden orden, OrdenEstado nuevo) {
        if (orden.getTipo() != OrdenTipo.SALON
                || nuevo != OrdenEstado.ENTREGADO
                || ESTADOS_TERMINALES.contains(orden.getEstado())) {
            return;
        }
        if (orden.getMesa() == null || orden.getMesa().getEstado() != MesaEstado.POR_COBRAR) {
            String estadoMesa = orden.getMesa() != null ? orden.getMesa().getEstado().name() : "SIN_MESA";
            throw new ConflictoDeEstadoException(
                    "La comanda #" + orden.getId()
                            + " no puede marcarse como ENTREGADO porque la mesa no está en POR_COBRAR (estado actual: "
                            + estadoMesa + ").");
        }
    }

    /**
     * A RECOJO order is handed over only against its ticket (POL-&lt;order id&gt;),
     * compared ignoring
     * case, spaces and dashes. The customer number is not accepted: it is short and
     * guessable.
     */
    private void validarTicketDeRecojo(Orden orden, ActualizarEstadoRequest request) {
        if (orden.getTipo() != OrdenTipo.RECOJO || request.getEstado() != OrdenEstado.ENTREGADO
                || orden.getEstado() == OrdenEstado.ENTREGADO) {
            return;
        }
        String codigo = request.getCodigoTicket();
        if (codigo == null || codigo.isBlank()) {
            throw new IllegalArgumentException("El código de ticket es obligatorio para entregar el pedido de recojo #"
                    + orden.getId() + ".");
        }
        String normalizado = codigo.replaceAll("[\\s-]", "").toUpperCase(java.util.Locale.ROOT);
        if (!normalizado.equals("POL" + orden.getId())) {
            throw new IllegalArgumentException("El código de ticket no corresponde al pedido #" + orden.getId() + ".");
        }
    }

    /**
     * S3.1: el mozo marca que ya entregó el pedido en mesa. Es una marca
     * persistida, no un estado:
     * la orden sigue en LISTO y la mesa se libera recién al cobrar (LISTO →
     * ENTREGADO).
     * Idempotente: si ya estaba servida devuelve la misma marca sin reescribirla.
     */
    @Transactional
    public OrdenResponse marcarServido(Long id, Long usuarioId) {
        Orden orden = buscarOFallarConBloqueo(id);

        if (orden.getTipo() != OrdenTipo.SALON) {
            throw new IllegalArgumentException(
                    "Solo las comandas de salón se marcan como servidas; el pedido #" + id
                            + " es de tipo " + orden.getTipo() + ".");
        }

        if (ESTADOS_TERMINALES.contains(orden.getEstado())) {
            throw new ConflictoDeEstadoException(
                    "La comanda #" + id + " ya está " + orden.getEstado()
                            + " y no puede marcarse como servida.");
        }

        if (!orden.getEstado().esListo()) {
            throw new ConflictoDeEstadoException(
                    "La comanda #" + id + " todavía no está lista (estado actual: "
                            + orden.getEstado() + ").");
        }

        if (orden.getServidoEn() != null) {
            return OrdenResponse.from(orden);
        }

        orden.setServidoEn(LocalDateTime.now());
        orden.setServidoPor(usuarioId != null && usuarioId > 0 ? usuarioId : null);

        ordenRepository.save(orden);
        log.info("Comanda #{} marcada como servida en mesa (usuario: {})", id, usuarioId);
        OrdenResponse respuesta = OrdenResponse.from(orden);
        MesaResponse mesaActualizada = orden.getMesa() != null ? mesaService.mapearMesaConOrdenActiva(orden.getMesa())
                : null;
        ejecutarTrasCommit(() -> {
            if (mesaActualizada != null) {
                salonEventPublisher.notificarMesaActualizada(mesaActualizada);
            }
        });
        return respuesta;
    }

    /**
     * S10 — reclamo atómico del pedido por parte del repartidor.
     *
     * El bloqueo pesimista sobre la fila es lo que garantiza que un pedido no se
     * reparta dos
     * veces: si dos repartidores reclaman a la vez, el segundo espera a que el
     * primero confirme y
     * después ve el {@code repartidorId} ya asignado, así que recibe 409 en vez de
     * pisarlo (el
     * {@code @Version} de la entidad es la segunda red por si la escritura no
     * pasara por el lock).
     *
     * No cambia el estado: pasar a {@code EN_CAMINO} sigue siendo la acción
     * explícita y separada
     * del repartidor, y esa transición ya exige que haya {@code repartidorId} —
     * justo lo que este
     * reclamo provee.
     */
    @Transactional
    public OrdenResponse reclamarParaEntrega(Long id, Long repartidorId) {
        if (repartidorId == null || repartidorId <= 0) {
            throw new IllegalArgumentException("No se pudo identificar al repartidor que toma el pedido.");
        }

        Orden orden = buscarOFallarConBloqueo(id);

        if (orden.getTipo() != OrdenTipo.DELIVERY) {
            throw new ConflictoDeEstadoException(
                    "Solo los pedidos de delivery se pueden tomar para entrega; el pedido #" + id
                            + " es de tipo " + orden.getTipo() + ".");
        }

        if (!orden.getEstado().esListo()) {
            throw new ConflictoDeEstadoException(
                    "El pedido #" + id + " todavía no está listo para entregar (estado actual: "
                            + orden.getEstado() + ").");
        }

        if (orden.getRepartidorId() != null && orden.getRepartidorId() > 0) {
            throw new ConflictoDeEstadoException(
                    "El pedido #" + id + " ya fue tomado por un repartidor.");
        }

        orden.setRepartidorId(repartidorId);
        ordenRepository.save(orden);
        log.info("Pedido #{} tomado por el repartidor {} para entrega (sigue en {})",
                id, repartidorId, orden.getEstado());
        return OrdenResponse.from(orden);
    }

    /**
     * Confirma la llamada de validación para un pedido en PENDIENTE_CONFIRMACION
     * (ContraPago).
     * Pasa la orden a PREPARANDO para que cocina comience a elaborar.
     *
     * After the 15 min window the order is cancelled (as the scheduler would) and
     * the call answers
     * 409. {@code noRollbackFor} keeps that cancellation even though the method
     * throws.
     */
    @Transactional(noRollbackFor = ConflictoDeEstadoException.class)
    public OrdenResponse confirmarLlamada(Long id, Long cajeroId) {
        Orden orden = buscarOFallarConBloqueo(id);
        if (orden.getEstado() != OrdenEstado.PENDIENTE_CONFIRMACION) {
            throw new ConflictoDeEstadoException(
                    "El pedido #" + id + " no está en PENDIENTE_CONFIRMACION (estado actual: " + orden.getEstado()
                            + ")");
        }
        if (orden.getCreadoEn() != null
                && LocalDateTime.now().isAfter(orden.getCreadoEn().plusMinutes(MINUTOS_PLAZO_CONFIRMACION))) {
            log.warn("Pedido #{} cancelado: la llamada se confirmó fuera del plazo de {} min",
                    id, MINUTOS_PLAZO_CONFIRMACION);
            ActualizarEstadoRequest cancelacion = new ActualizarEstadoRequest();
            cancelacion.setEstado(OrdenEstado.CANCELADO);
            actualizarEstado(id, cancelacion, cajeroId);
            throw new ConflictoDeEstadoException("El plazo de 15 minutos para confirmar la llamada venció");
        }
        orden.setLlamadaConfirmacionAt(LocalDateTime.now());
        // The confirmed order enters the kitchen queue (RECIBIDO, "por preparar"): the
        // kitchen
        // starts it. Jumping to PREPARANDO left the cook with only a "Listo" button.
        ActualizarEstadoRequest req = new ActualizarEstadoRequest();
        req.setEstado(OrdenEstado.RECIBIDO);
        return actualizarEstado(id, req, cajeroId);
    }

    /**
     * Registra un intento fallido de llamada para ContraPago.
     * D2.9: entre intentos de llamada deben pasar al menos 5 minutos (calculado con
     * {@code actualizadoEn}).
     * Si alcanza 2 intentos fallidos válidos, el pedido se cancela automáticamente
     * y repone stock.
     */
    @Transactional
    public OrdenResponse registrarIntentoLlamada(Long id, Long cajeroId, String observaciones) {
        Orden orden = buscarOFallarConBloqueo(id);
        if (orden.getEstado() != OrdenEstado.PENDIENTE_CONFIRMACION) {
            throw new ConflictoDeEstadoException(
                    "El pedido #" + id + " no está en PENDIENTE_CONFIRMACION (estado actual: " + orden.getEstado()
                            + ")");
        }
        int intentosPrevios = orden.getIntentosLlamada() != null ? orden.getIntentosLlamada() : 0;
        LocalDateTime ahora = LocalDateTime.now(clock);
        if (intentosPrevios >= 1 && orden.getActualizadoEn() != null) {
            LocalDateTime habilitadoDesde = orden.getActualizadoEn().plusMinutes(MINUTOS_ENTRE_INTENTOS_LLAMADA);
            if (ahora.isBefore(habilitadoDesde)) {
                long faltan = java.time.Duration.between(ahora, habilitadoDesde).toMinutes() + 1;
                throw new ConflictoDeEstadoException(
                        "Debes esperar al menos " + MINUTOS_ENTRE_INTENTOS_LLAMADA
                                + " minutos entre intentos de llamada para el pedido #" + id
                                + " (faltan " + faltan + " min).");
            }
        }
        int intentos = intentosPrevios + 1;
        orden.setIntentosLlamada(intentos);
        orden.setActualizadoEn(ahora);
        if (observaciones != null && !observaciones.isBlank()) {
            String obsPrevia = orden.getObservaciones() != null ? orden.getObservaciones() + " | " : "";
            orden.setObservaciones(obsPrevia + "Intento llamada " + intentos + ": " + observaciones);
        }
        if (intentos >= 2) {
            log.warn("Pedido #{} cancelado tras 2 intentos de llamada fallidos", id);
            ActualizarEstadoRequest req = new ActualizarEstadoRequest();
            req.setEstado(OrdenEstado.CANCELADO);
            return actualizarEstado(id, req, cajeroId);
        }
        ordenRepository.save(orden);
        return OrdenResponse.from(orden);
    }

    /**
     * El repartidor notifica que llegó al domicilio del cliente e inicia el
     * cronómetro de 30 min.
     */
    @Transactional
    public OrdenResponse marcarEnPuerta(Long id, Long repartidorId) {
        Orden orden = buscarOFallarConBloqueo(id);
        if (orden.getTipo() != OrdenTipo.DELIVERY) {
            throw new IllegalArgumentException("Solo pedidos de delivery pueden pasar a EN_PUERTA");
        }
        if (orden.getEstado() != OrdenEstado.EN_CAMINO) {
            throw new ConflictoDeEstadoException(
                    "El pedido #" + id + " debe estar EN_CAMINO para marcar EN_PUERTA (actual: " + orden.getEstado()
                            + ")");
        }
        if (orden.getRepartidorId() != null && repartidorId != null && repartidorId > 0
                && !orden.getRepartidorId().equals(repartidorId)) {
            throw new ConflictoDeEstadoException(
                    "El pedido #" + id + " está asignado al motorizado #" + orden.getRepartidorId()
                            + "; el motorizado #" + repartidorId + " no puede marcarlo en puerta.");
        }
        ActualizarEstadoRequest req = new ActualizarEstadoRequest();
        req.setEstado(OrdenEstado.EN_PUERTA);
        req.setRepartidorId(repartidorId);
        return actualizarEstado(id, req, repartidorId);
    }

    /**
     * Declara un pedido como fantasma y dispara el protocolo de sanción. Las
     * unidades del
     * pedido no vuelven al stock: la comida ya salió de cocina.
     */
    @Transactional
    public OrdenResponse declararPedidoFantasma(Long id, String motivo, Long usuarioId) {
        Orden orden = buscarOFallarConBloqueo(id);
        if (ESTADOS_TERMINALES.contains(orden.getEstado())) {
            throw new ConflictoDeEstadoException(
                    "El pedido #" + id + " ya está en estado terminal: " + orden.getEstado());
        }
        if (usuarioId != null && usuarioId > 0) {
            validarPlazoPedidoFantasma(orden);
        }
        String motivoFinal = (motivo != null && !motivo.isBlank())
                ? motivo
                : (orden.getTipo() == OrdenTipo.DELIVERY ? "NO_ENTREGADO" : "ABANDONADO");
        orden.setMotivoFantasma(motivoFinal);

        ActualizarEstadoRequest req = new ActualizarEstadoRequest();
        req.setEstado(OrdenEstado.PEDIDO_FANTASMA);
        return actualizarEstado(id, req, usuarioId);
    }

    /**
     * Window to confirm a ContraPago call, counted from the order creation (same
     * SLA as the scheduler).
     */
    static final long MINUTOS_PLAZO_CONFIRMACION = 15;
    /** D2.9: intervalo mínimo entre intentos de llamada fallidos. */
    static final long MINUTOS_ENTRE_INTENTOS_LLAMADA = 5;
    /** Plazo en puerta (delivery) antes de poder declarar el pedido fantasma. */
    static final long MINUTOS_ESPERA_PUERTA = 30;
    /** Plazo en tienda (recojo) antes de poder declarar el pedido fantasma. */
    static final long MINUTOS_ESPERA_RECOJO = 60;

    /**
     * Compuertas del PATCH genérico del personal: el pago verificado, la llamada de
     * confirmación y
     * el cobro en efectivo se registran por sus flujos propios y no se pueden
     * saltar con un estado.
     */
    private void validarCompuertasDeNegocio(Orden orden, OrdenEstado nuevo) {
        OrdenEstado actual = orden.getEstado();
        if (actual == nuevo)
            return;

        if (nuevo == OrdenEstado.PEDIDO_FANTASMA) {
            throw new ConflictoDeEstadoException(
                    "El pedido fantasma se declara con POST /ordenes/" + orden.getId()
                            + "/pedido-fantasma, no cambiando el estado.");
        }
        // Entering the kitchen queue (RECIBIDO) or preparation from an unpaid /
        // unconfirmed order.
        if (nuevo.esPreparacion() || nuevo == OrdenEstado.RECIBIDO) {
            if (actual == OrdenEstado.PENDIENTE_PAGO) {
                throw new ConflictoDeEstadoException(
                        "El pedido #" + orden.getId() + " espera pago: el pago debe verificarse "
                                + "a través del flujo de pagos (payments-service) antes de pasar a preparación.");
            }
            if (actual == OrdenEstado.PENDIENTE_CONFIRMACION && orden.getLlamadaConfirmacionAt() == null) {
                throw new ConflictoDeEstadoException(
                        "El pedido #" + orden.getId() + " requiere confirmar la llamada al cliente: "
                                + "usa POST /ordenes/" + orden.getId() + "/confirmar-llamada.");
            }
        }
        if (nuevo == OrdenEstado.ENTREGADO
                && (orden.getTipo() == OrdenTipo.DELIVERY || orden.getTipo() == OrdenTipo.RECOJO)
                && Boolean.TRUE.equals(orden.getRequiereCobroEfectivo())) {
            throw new ConflictoDeEstadoException(
                    "El pedido #" + orden.getId() + " se paga en efectivo: registra el cobro "
                            + "(payments cobro-efectivo) antes de marcarlo como ENTREGADO.");
        }
    }

    /**
     * Un actor humano solo puede declarar fantasma cuando ya venció la espera del
     * tipo de pedido.
     */
    private void validarPlazoPedidoFantasma(Orden orden) {
        LocalDateTime ahora = LocalDateTime.now();
        if (orden.getTipo() == OrdenTipo.DELIVERY) {
            if (orden.getEstado() != OrdenEstado.EN_PUERTA || orden.getEnPuertaAt() == null) {
                throw new ConflictoDeEstadoException(
                        "El pedido #" + orden.getId() + " debe estar EN_PUERTA para declararlo fantasma.");
            }
            exigirEspera(orden, orden.getEnPuertaAt().plusMinutes(MINUTOS_ESPERA_PUERTA), ahora, "en la puerta");
        } else if (orden.getTipo() == OrdenTipo.RECOJO) {
            if (!orden.getEstado().esListo() || orden.getListoAt() == null) {
                throw new ConflictoDeEstadoException(
                        "El pedido #" + orden.getId() + " debe estar listo para recoger para declararlo fantasma.");
            }
            exigirEspera(orden, orden.getListoAt().plusMinutes(MINUTOS_ESPERA_RECOJO), ahora, "en tienda");
        }
    }

    private void exigirEspera(Orden orden, LocalDateTime venceEn, LocalDateTime ahora, String lugar) {
        if (venceEn.isAfter(ahora)) {
            long faltan = java.time.Duration.between(ahora, venceEn).toMinutes() + 1;
            throw new ConflictoDeEstadoException(
                    "Aún no se cumple la espera " + lugar + " del pedido #" + orden.getId()
                            + ": faltan " + faltan + " min para declararlo fantasma.");
        }
    }

    private void validarRequest(CrearOrdenRequest request) {
        if (request.getTipo() == OrdenTipo.SALON && request.getMesaId() == null) {
            throw new IllegalArgumentException("El número de mesa es obligatorio para pedidos de salón");
        }
        if (request.getTipo() == OrdenTipo.DELIVERY) {
            if (request.getDireccionEntrega() == null || request.getDireccionEntrega().isBlank()) {
                throw new IllegalArgumentException("La dirección de entrega es obligatoria para delivery");
            }
        }
        // POST /ordenes is public: an order may only start waiting for its payment
        // (capture or
        // call). Any later state would send it to the kitchen without the cashier's
        // validation.
        if (request.getEstadoInicial() != null && !ESTADOS_INICIALES_PERMITIDOS.contains(request.getEstadoInicial())) {
            throw new IllegalArgumentException("El estado inicial " + request.getEstadoInicial()
                    + " no está permitido: use RECIBIDO, PENDIENTE_PAGO o PENDIENTE_CONFIRMACION");
        }
        if (request.getEstadoInicial() == OrdenEstado.PENDIENTE_CONFIRMACION) {
            if (request.getTelefonoCliente() == null || request.getTelefonoCliente().isBlank()) {
                throw new IllegalArgumentException(
                        "El teléfono del cliente es obligatorio para pedidos en PENDIENTE_CONFIRMACION");
            }
            if (com.sistema.polleria.orders.util.TelefonoUtil.normalizar(request.getTelefonoCliente()) == null) {
                throw new IllegalArgumentException(
                        "El teléfono del cliente no es válido: debe ser un celular peruano de 9 dígitos para confirmar por llamada");
            }
        }
    }

    private void validarTransicionEstado(OrdenEstado actual, OrdenEstado nuevo, OrdenTipo tipo) {
        if (actual == nuevo)
            return;

        // Terminal states cannot be changed
        if (actual == OrdenEstado.ENTREGADO || actual == OrdenEstado.CANCELADO
                || actual == OrdenEstado.PEDIDO_FANTASMA) {
            throw new IllegalArgumentException("Transición de estado inválida: " + actual + " → " + nuevo);
        }

        // An order on its way or at the door has left the store: it ends as ENTREGADO
        // or
        // PEDIDO_FANTASMA, never cancelled (the food and the courier trip are already
        // spent).
        if (nuevo == OrdenEstado.CANCELADO
                && (actual == OrdenEstado.EN_CAMINO || actual == OrdenEstado.EN_PUERTA)) {
            throw new IllegalArgumentException("El pedido ya salió a reparto (" + actual
                    + ") y no se puede cancelar: márcalo ENTREGADO o PEDIDO_FANTASMA.");
        }

        // Any other active order can be cancelled
        if (nuevo == OrdenEstado.CANCELADO)
            return;

        // Transitions to PEDIDO_FANTASMA
        if (nuevo == OrdenEstado.PEDIDO_FANTASMA) {
            if (tipo == OrdenTipo.DELIVERY && (actual == OrdenEstado.EN_PUERTA || actual == OrdenEstado.EN_CAMINO))
                return;
            if (tipo == OrdenTipo.RECOJO && actual.esListo())
                return;
            throw new IllegalArgumentException(
                    "Transición a PEDIDO_FANTASMA no permitida desde " + actual + " para tipo " + tipo);
        }

        boolean valido = switch (actual) {
            case RECIBIDO -> nuevo.esPreparacion() || nuevo == OrdenEstado.PENDIENTE_CONFIRMACION
                    || nuevo == OrdenEstado.PENDIENTE_PAGO;
            // A confirmed call or an approved payment enters the kitchen queue (RECIBIDO).
            case PENDIENTE_CONFIRMACION, PENDIENTE_PAGO -> nuevo == OrdenEstado.RECIBIDO || nuevo.esPreparacion();
            case EN_PREPARACION, PREPARANDO -> nuevo.esListo();
            case LISTO, LISTO_PARA_ENTREGAR -> (tipo == OrdenTipo.DELIVERY)
                    ? (nuevo == OrdenEstado.EN_CAMINO || nuevo == OrdenEstado.ENTREGADO)
                    : (nuevo == OrdenEstado.ENTREGADO);
            case EN_CAMINO -> nuevo == OrdenEstado.EN_PUERTA || nuevo == OrdenEstado.ENTREGADO;
            case EN_PUERTA -> nuevo == OrdenEstado.ENTREGADO;
            default -> false;
        };

        if (!valido) {
            log.warn("Transición de estado rechazada: {} → {} (tipo: {})", actual, nuevo, tipo);
            throw new IllegalArgumentException("Transición de estado inválida: " + actual + " → " + nuevo);
        }
    }

    public Orden buscarOFallar(Long id) {
        return ordenRepository.findById(id)
                .orElseThrow(() -> new NoSuchElementException("Orden no encontrada: " + id));
    }

    /**
     * Igual que {@link #buscarOFallar(Long)} pero con bloqueo pesimista sobre la
     * fila de la orden.
     * Se usa en mutaciones idempotentes/acumulativas para que dos peticiones
     * simultáneas no se
     * pisen (servir dos veces, agregar ítems en paralelo).
     */
    private static void ejecutarTrasCommit(Runnable accion) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    accion.run();
                }
            });
        } else {
            accion.run();
        }
    }

    private Orden buscarOFallarConBloqueo(Long id) {
        return ordenRepository.buscarConBloqueo(id)
                .or(() -> ordenRepository.findById(id))
                .orElseThrow(() -> new NoSuchElementException("Orden no encontrada: " + id));
    }
}
