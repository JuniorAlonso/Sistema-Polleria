import { TestBed, fakeAsync, tick, discardPeriodicTasks } from '@angular/core/testing';
import { ActivatedRoute, Router, provideRouter } from '@angular/router';
import { BehaviorSubject, of } from 'rxjs';
import { CheckoutStatusComponent } from './checkout-status.component';
import { PaymentService } from '../../../core/services/payment.service';
import { OrdersService } from '../../../core/services/orders.service';
import { OrdersApiService } from '../../../core/api/orders-api.service';
import { FinanceService } from '../../../core/services/finance.service';
import { CartService } from '../../../core/services/cart.service';
import { BackendComprobanteResponse, BackendOrdenResponse } from '../../../core/models/api-contracts.model';
import { Order } from '../../../core/models/order.model';
import { PaymentStatus, PaymentTransaction } from '../../../core/models/payment.model';

describe('CheckoutStatusComponent', () => {
  let payments: jasmine.SpyObj<PaymentService>;
  let orders: jasmine.SpyObj<OrdersService>;
  let ordersApi: jasmine.SpyObj<OrdersApiService>;
  let finance: jasmine.SpyObj<FinanceService>;
  let cart: jasmine.SpyObj<CartService>;
  let router: Router;
  let queryParams: BehaviorSubject<Record<string, string>>;

  const tx = (estado: PaymentStatus): PaymentTransaction => ({
    id: '9', orderId: '55', metodo: 'TARJETA', monto: 20, estado, fechaTransaccion: ''
  });

  function crear(params: Record<string, string>) {
    queryParams.next(params);
    const fixture = TestBed.createComponent(CheckoutStatusComponent);
    fixture.detectChanges();
    return fixture.componentInstance;
  }

  beforeEach(async () => {
    localStorage.removeItem('sanpollo_last_order');
    localStorage.removeItem('sanpollo_current_order');
    localStorage.removeItem('sanpollo_cajero_cobro');
    localStorage.removeItem('sanpollo_mp_pending_draft');
    queryParams = new BehaviorSubject<Record<string, string>>({});
    payments = jasmine.createSpyObj<PaymentService>('PaymentService', [
      'obtener',
      'obtenerPorOrden',
      'confirmarRetornoMercadoPago',
      'verificarPagoWeb',
      'confirmarPagoWeb'
    ]);
    payments.confirmarRetornoMercadoPago.and.returnValue(of(tx('PENDIENTE')));
    payments.obtenerPorOrden.and.returnValue(of(null));
    orders = jasmine.createSpyObj<OrdersService>('OrdersService', ['getOrderByTrackingCode', 'createOrder']);
    orders.getOrderByTrackingCode.and.returnValue(of(undefined));
    ordersApi = jasmine.createSpyObj<OrdersApiService>('OrdersApiService', ['crear']);
    finance = jasmine.createSpyObj<FinanceService>('FinanceService', ['registrarVentaEnCaja']);
    cart = jasmine.createSpyObj<CartService>('CartService', ['clearCart']);
    await TestBed.configureTestingModule({
      imports: [CheckoutStatusComponent],
      providers: [
        provideRouter([]),
        { provide: PaymentService, useValue: payments },
        { provide: OrdersService, useValue: orders },
        { provide: OrdersApiService, useValue: ordersApi },
        { provide: FinanceService, useValue: finance },
        { provide: CartService, useValue: cart },
        { provide: ActivatedRoute, useValue: { get queryParams() { return queryParams; } } }
      ]
    }).compileComponents();
    router = TestBed.inject(Router);
    spyOn(router, 'navigate').and.resolveTo(true);
  });

  afterEach(() => {
    localStorage.removeItem('sanpollo_cajero_cobro');
    localStorage.removeItem('sanpollo_mp_pending_draft');
  });

  it('does not show SUCCESS nor clear the cart for a bare visit without asking the backend', fakeAsync(() => {
    const c = crear({});
    expect(c.currentStatus()).toBe('PENDING');
    expect(cart.clearCart).not.toHaveBeenCalled();
    discardPeriodicTasks();
  }));

  it('shows SUCCESS and clears the cart only when the backend says APROBADO', fakeAsync(() => {
    payments.obtener.and.returnValue(of(tx('APROBADO')));
    const c = crear({ external_reference: '9', collection_status: 'approved' });
    expect(payments.obtener).toHaveBeenCalledWith(9);
    expect(c.currentStatus()).toBe('SUCCESS');
    expect(cart.clearCart).toHaveBeenCalledTimes(1);
    discardPeriodicTasks();
  }));

  it('stays PENDING when MP says approved but the backend payment is not approved yet', fakeAsync(() => {
    payments.obtener.and.returnValue(of(tx('PENDIENTE')));
    const c = crear({ external_reference: '9', collection_status: 'approved' });
    expect(c.currentStatus()).toBe('PENDING');
    expect(cart.clearCart).not.toHaveBeenCalled();
    discardPeriodicTasks();
  }));

  it('shows FAILURE when the backend says RECHAZADO', fakeAsync(() => {
    payments.obtener.and.returnValue(of(tx('RECHAZADO')));
    const c = crear({ external_reference: '9' });
    expect(c.currentStatus()).toBe('FAILURE');
    expect(cart.clearCart).not.toHaveBeenCalled();
  }));

  it('moves from PENDING to SUCCESS when polling sees APROBADO', fakeAsync(() => {
    let estado: PaymentStatus = 'PENDIENTE';
    payments.obtener.and.callFake(() => of(tx(estado)));
    const c = crear({ external_reference: '9', status: 'pending' });
    expect(c.currentStatus()).toBe('PENDING');
    estado = 'APROBADO';
    tick(3000);
    expect(c.currentStatus()).toBe('SUCCESS');
    expect(cart.clearCart).toHaveBeenCalledTimes(1);
    discardPeriodicTasks();
  }));

  it('flags an explicit still-pending message after the polling attempt limit', fakeAsync(() => {
    payments.obtener.and.returnValue(of(tx('PENDIENTE')));
    const c = crear({ external_reference: '9' });
    tick(3000 * 21);
    expect(c.pollingAgotado()).toBeTrue();
    expect(c.currentStatus()).toBe('PENDING');
    expect(cart.clearCart).not.toHaveBeenCalled();
    discardPeriodicTasks();
  }));

  it('uses obtenerPorOrden with ordenId stored separately without treating order id as pagoId (FE-04)', fakeAsync(() => {
    localStorage.setItem('sanpollo_last_order', JSON.stringify({ ordenId: 77, code: 'POL-77', total: 42 }));
    payments.obtenerPorOrden.and.returnValue(of({
      id: '199', orderId: '77', metodo: 'TARJETA', monto: 42, estado: 'APROBADO', fechaTransaccion: ''
    }));
    const c = crear({});
    expect(payments.obtener).not.toHaveBeenCalled();
    expect(payments.obtenerPorOrden).toHaveBeenCalledWith(77);
    expect(c.currentStatus()).toBe('SUCCESS');
    expect(localStorage.getItem('sanpollo_last_order')).toBeNull();
    discardPeriodicTasks();
  }));

  it('treats REEMBOLSADO as FAILURE instead of PENDING (FE-08)', fakeAsync(() => {
    payments.obtener.and.returnValue(of(tx('REEMBOLSADO')));
    const c = crear({ external_reference: '9' });
    expect(c.currentStatus()).toBe('FAILURE');
    discardPeriodicTasks();
  }));

  it('stops polling once confirmarRetornoMercadoPago approves payment (FE-17)', fakeAsync(() => {
    let llamadas = 0;
    payments.confirmarRetornoMercadoPago.and.returnValue(of(tx('APROBADO')));
    payments.obtener.and.callFake(() => {
      llamadas++;
      return of(tx('PENDIENTE'));
    });
    const c = crear({ external_reference: '9', collection_status: 'approved' });
    const llamadasIniciales = llamadas;
    tick(9000);
    expect(c.currentStatus()).toBe('SUCCESS');
    expect(llamadas).toBe(llamadasIniciales);
    discardPeriodicTasks();
  }));

  describe('deferred web checkout draft flow', () => {
    const draft = {
      orderData: {
        id: '0',
        codigoSeguimiento: '',
        cliente: { nombre: 'Ana', celular: '912345678', direccion: 'Av. Lima 1' },
        items: [],
        tipo: 'DELIVERY',
        estado: 'PENDIENTE_PAGO',
        metodoPago: 'TARJETA',
        subtotal: 30,
        costoEnvio: 5,
        descuento: 0,
        total: 35,
        createdAt: '',
        updatedAt: ''
      } as Order,
      referenciaExterna: 'WEB-draft-1',
      total: 35
    };

    beforeEach(() => {
      localStorage.setItem('sanpollo_mp_pending_draft', JSON.stringify(draft));
    });

    it('shows FAILURE and never creates order or payment when return is not /success + approved', fakeAsync(() => {
      spyOnProperty(router, 'url', 'get').and.returnValue('/checkout/failure');
      const c = crear({ status: 'rejected', external_reference: 'WEB-draft-1' });

      expect(c.currentStatus()).toBe('FAILURE');
      expect(payments.verificarPagoWeb).not.toHaveBeenCalled();
      expect(orders.createOrder).not.toHaveBeenCalled();
      expect(payments.confirmarPagoWeb).not.toHaveBeenCalled();
      expect(cart.clearCart).not.toHaveBeenCalled();
      expect(localStorage.getItem('sanpollo_mp_pending_draft')).toBeNull();
    }));

    it('shows FAILURE and never creates order when verificarPagoWeb returns aprobado=false', fakeAsync(() => {
      spyOnProperty(router, 'url', 'get').and.returnValue('/checkout/success');
      payments.verificarPagoWeb.and.returnValue(of({
        aprobado: false,
        estado: 'rejected',
        paymentId: '98765',
        referenciaExterna: 'WEB-draft-1',
        monto: 35
      }));

      const c = crear({ collection_status: 'approved', payment_id: '98765', external_reference: 'WEB-draft-1' });

      expect(payments.verificarPagoWeb).toHaveBeenCalledWith('98765', 'WEB-draft-1', 35);
      expect(c.currentStatus()).toBe('FAILURE');
      expect(orders.createOrder).not.toHaveBeenCalled();
      expect(payments.confirmarPagoWeb).not.toHaveBeenCalled();
      expect(cart.clearCart).not.toHaveBeenCalled();
    }));

    it('creates order, registers approved payment, clears cart, and shows SUCCESS when Mercado Pago approves', fakeAsync(() => {
      spyOnProperty(router, 'url', 'get').and.returnValue('/checkout/success');
      payments.verificarPagoWeb.and.returnValue(of({
        aprobado: true,
        estado: 'approved',
        paymentId: '987654',
        referenciaExterna: 'WEB-draft-1',
        monto: 35
      }));
      orders.createOrder.and.returnValue(of({
        id: '180',
        codigoSeguimiento: 'POL-180',
        total: 35
      } as Order));
      payments.confirmarPagoWeb.and.returnValue(of(tx('APROBADO')));

      const c = crear({ collection_status: 'approved', payment_id: '987654', external_reference: 'WEB-draft-1' });

      expect(orders.createOrder).toHaveBeenCalledWith(draft.orderData);
      expect(payments.confirmarPagoWeb).toHaveBeenCalledWith(180, '987654', 'WEB-draft-1');
      expect(c.currentStatus()).toBe('SUCCESS');
      expect(c.trackingCode()).toBe('POL-180');
      expect(cart.clearCart).toHaveBeenCalledTimes(1);
      expect(localStorage.getItem('sanpollo_mp_pending_draft')).toBeNull();
      discardPeriodicTasks();
    }));
  });

  describe('deferred Cajero Mercado Pago draft flows', () => {
    it('CAJERO_SALON failure marks volverACajero without registering payment or setting sanpollo_cajero_cobro', fakeAsync(() => {
      localStorage.setItem('sanpollo_mp_pending_draft', JSON.stringify({
        origen: 'CAJERO_SALON',
        ordenId: '101',
        codigoOrden: 'POL-101',
        datosFiscales: { tipo: 'BOLETA', nombre: 'Mesa 4' },
        referenciaExterna: 'SALON-101-1',
        total: 45
      }));
      spyOnProperty(router, 'url', 'get').and.returnValue('/checkout/failure');

      const c = crear({ status: 'rejected', external_reference: 'SALON-101-1' });

      expect(c.currentStatus()).toBe('FAILURE');
      expect(c.volverACajero()).toBeTrue();
      expect(payments.confirmarPagoWeb).not.toHaveBeenCalled();
      expect(localStorage.getItem('sanpollo_cajero_cobro')).toBeNull();
      expect(localStorage.getItem('sanpollo_mp_pending_draft')).toBeNull();
    }));

    it('CAJERO_SALON success confirms payment, stores sanpollo_cajero_cobro, and prepares redirect with mpOrdenId', fakeAsync(() => {
      const fiscal = { tipo: 'BOLETA', nombre: 'Mesa 4' };
      localStorage.setItem('sanpollo_mp_pending_draft', JSON.stringify({
        origen: 'CAJERO_SALON',
        ordenId: '101',
        codigoOrden: 'POL-101',
        datosFiscales: fiscal,
        referenciaExterna: 'SALON-101-1',
        total: 45
      }));
      spyOnProperty(router, 'url', 'get').and.returnValue('/checkout/success');
      payments.verificarPagoWeb.and.returnValue(of({
        aprobado: true,
        estado: 'approved',
        paymentId: '445566',
        referenciaExterna: 'SALON-101-1',
        monto: 45
      }));
      payments.confirmarPagoWeb.and.returnValue(of(tx('APROBADO')));

      const c = crear({ collection_status: 'approved', payment_id: '445566', external_reference: 'SALON-101-1' });

      expect(payments.confirmarPagoWeb).toHaveBeenCalledWith(101, '445566', 'SALON-101-1');
      expect(c.currentStatus()).toBe('SUCCESS');
      expect(c.cajeroOrdenId()).toBe('101');
      expect(c.volverACajero()).toBeTrue();
      expect(localStorage.getItem('sanpollo_mp_pending_draft')).toBeNull();
      expect(JSON.parse(localStorage.getItem('sanpollo_cajero_cobro')!).ordenId).toBe(101);
      discardPeriodicTasks();
    }));

    it('CAJERO_MOSTRADOR failure never creates order, payment, or cash entry', fakeAsync(() => {
      localStorage.setItem('sanpollo_mp_pending_draft', JSON.stringify({
        origen: 'CAJERO_MOSTRADOR',
        crearOrdenBody: { tipo: 'RECOJO', items: [{ productoId: 1, cantidad: 1 }] },
        datosFiscales: { tipo: 'BOLETA', nombre: 'Mostrador' },
        referenciaExterna: 'MOSTRADOR-1',
        total: 40
      }));
      spyOnProperty(router, 'url', 'get').and.returnValue('/checkout/pending');

      const c = crear({ status: 'pending', external_reference: 'MOSTRADOR-1' });

      expect(c.currentStatus()).toBe('FAILURE');
      expect(c.volverACajero()).toBeTrue();
      expect(ordersApi.crear).not.toHaveBeenCalled();
      expect(payments.confirmarPagoWeb).not.toHaveBeenCalled();
      expect(finance.registrarVentaEnCaja).not.toHaveBeenCalled();
    }));

    it('CAJERO_MOSTRADOR success creates order, confirms payment, registers cash sale, and shows SUCCESS', fakeAsync(() => {
      const crearBody = { tipo: 'RECOJO', canalOrigen: 'SALON', estadoInicial: 'PENDIENTE_PAGO', items: [{ productoId: 1, cantidad: 1 }] };
      const fiscal = { tipo: 'BOLETA', tipoDoc: 'DNI', numDoc: '12345678', nombre: 'Carlos' };
      localStorage.setItem('sanpollo_mp_pending_draft', JSON.stringify({
        origen: 'CAJERO_MOSTRADOR',
        crearOrdenBody: crearBody,
        datosFiscales: fiscal,
        referenciaExterna: 'MOSTRADOR-2',
        total: 40
      }));
      spyOnProperty(router, 'url', 'get').and.returnValue('/checkout/success');
      payments.verificarPagoWeb.and.returnValue(of({
        aprobado: true,
        estado: 'approved',
        paymentId: '778899',
        referenciaExterna: 'MOSTRADOR-2',
        monto: 40
      }));
      ordersApi.crear.and.returnValue(of({ id: 250, total: 40 } as unknown as BackendOrdenResponse));
      payments.confirmarPagoWeb.and.returnValue(of(tx('APROBADO')));
      finance.registrarVentaEnCaja.and.returnValue(of({ serieCorrelativo: 'B001-55', total: 40 } as BackendComprobanteResponse));

      const c = crear({ collection_status: 'approved', payment_id: '778899', external_reference: 'MOSTRADOR-2' });

      expect(ordersApi.crear).toHaveBeenCalledWith(crearBody);
      expect(payments.confirmarPagoWeb).toHaveBeenCalledWith(250, '778899', 'MOSTRADOR-2');
      expect(finance.registrarVentaEnCaja).toHaveBeenCalledWith(250, fiscal as never, false);
      expect(c.currentStatus()).toBe('SUCCESS');
      expect(c.trackingCode()).toBe('POL-250');
      expect(c.volverACajero()).toBeTrue();
      expect(localStorage.getItem('sanpollo_mp_pending_draft')).toBeNull();
      discardPeriodicTasks();
    }));
  });
});
