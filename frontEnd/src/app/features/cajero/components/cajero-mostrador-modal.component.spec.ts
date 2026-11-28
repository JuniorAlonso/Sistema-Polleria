import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { of, throwError } from 'rxjs';
import { CajeroMostradorModalComponent } from './cajero-mostrador-modal.component';
import { OrdersApiService } from '../../../core/api/orders-api.service';
import { PaymentService } from '../../../core/services/payment.service';
import { FinanceService } from '../../../core/services/finance.service';
import { NotificationService } from '../../../core/services/notification.service';
import { BackendComprobanteResponse, BackendOrdenResponse } from '../../../core/models/api-contracts.model';
import { PaymentTransaction } from '../../../core/models/payment.model';

describe('CajeroMostradorModalComponent', () => {
  let fixture: ComponentFixture<CajeroMostradorModalComponent>;
  let component: CajeroMostradorModalComponent;
  let httpMock: HttpTestingController;
  let ordersApi: OrdersApiService;
  let paymentService: PaymentService;
  let financeService: jasmine.SpyObj<FinanceService>;
  let notify: NotificationService;

  const productosMock = [
    { id: 1, nombre: '1 Pollo a la Brasa', precio: 40, disponible: true, categoria: 'POLLOS' }
  ];

  const ordenCreadaMock = {
    id: 55,
    tipo: 'RECOJO',
    canalOrigen: 'SALON',
    estado: 'PENDIENTE_PAGO',
    total: 40
  } as unknown as BackendOrdenResponse;

  beforeEach(async () => {
    window.localStorage.removeItem('sanpollo_last_order');
    window.localStorage.removeItem('sanpollo_cajero_cobro');

    financeService = jasmine.createSpyObj<FinanceService>('FinanceService', ['registrarVentaEnCaja']);

    await TestBed.configureTestingModule({
      imports: [CajeroMostradorModalComponent],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        { provide: FinanceService, useValue: financeService }
      ]
    }).compileComponents();

    httpMock = TestBed.inject(HttpTestingController);
    ordersApi = TestBed.inject(OrdersApiService);
    paymentService = TestBed.inject(PaymentService);
    notify = TestBed.inject(NotificationService);
    spyOn(notify, 'showSuccess');
    spyOn(notify, 'showError');
  });

  afterEach(() => {
    httpMock.verify();
    window.localStorage.removeItem('sanpollo_last_order');
    window.localStorage.removeItem('sanpollo_cajero_cobro');
  });

  function crearComponente(cajaAbierta: boolean): void {
    fixture = TestBed.createComponent(CajeroMostradorModalComponent);
    fixture.componentRef.setInput('cajaAbierta', cajaAbierta);
    component = fixture.componentInstance;
    fixture.detectChanges();

    const req = httpMock.expectOne(r => r.url.includes('/productos'));
    req.flush(productosMock);
    fixture.detectChanges();
  }

  it('con caja cerrada arranca en MERCADO_PAGO y bloquea cobro en EFECTIVO', () => {
    crearComponente(false);

    expect(component.metodo()).toBe('MERCADO_PAGO');
    component.agregar(component.productos()[0]);
    expect(component.esValido()).toBeTrue();

    component.metodo.set('EFECTIVO');
    component.efectivoRecibidoInput = 50;
    expect(component.esValido()).toBeFalse();
  });

  it('en EFECTIVO inicia y confirma CONTRAENTREGA a APROBADO, registra venta atómica en caja y emite confirmado', () => {
    crearComponente(true);
    expect(component.metodo()).toBe('EFECTIVO');

    component.agregar(component.productos()[0]);
    component.efectivoRecibidoInput = 50;

    const crearSpy = spyOn(ordersApi, 'crear').and.returnValue(of(ordenCreadaMock));
    const iniciarSpy = spyOn(paymentService, 'iniciarPago').and.returnValue(
      of({ id: '9', orderId: '55', metodo: 'EFECTIVO_CONTRAENTREGA', monto: 40, estado: 'PENDIENTE', fechaTransaccion: '' } as PaymentTransaction)
    );
    const confirmarSpy = spyOn(paymentService, 'confirmarPago').and.returnValue(
      of({ id: '9', orderId: '55', metodo: 'EFECTIVO_CONTRAENTREGA', monto: 40, estado: 'APROBADO', fechaTransaccion: '' } as PaymentTransaction)
    );
    financeService.registrarVentaEnCaja.and.returnValue(
      of({ serieCorrelativo: 'B001-000010', total: 40 } as BackendComprobanteResponse)
    );
    const confirmadoSpy = spyOn(component.confirmado, 'emit');

    component.confirmar();

    expect(crearSpy).toHaveBeenCalledWith(jasmine.objectContaining({
      tipo: 'RECOJO',
      canalOrigen: 'SALON',
      estadoInicial: 'PENDIENTE_PAGO'
    }));
    expect(iniciarSpy).toHaveBeenCalledWith(55, 40, 'EFECTIVO_CONTRAENTREGA');
    expect(confirmarSpy).toHaveBeenCalledWith(9, jasmine.stringMatching(/Recibido S\/ 50\.00.*Vuelto S\/ 10\.00/), 'CONTRAENTREGA');
    expect(financeService.registrarVentaEnCaja).toHaveBeenCalledWith(55, { tipo: 'BOLETA', nombre: 'Mostrador' }, true);
    expect(notify.showSuccess).toHaveBeenCalledWith('Venta en mostrador registrada', 'Pedido #POL-55 enviado a cocina');
    expect(confirmadoSpy).toHaveBeenCalled();
  });

  it('con MERCADO_PAGO crea preferencia sin registrar en caja ni escribir sanpollo_cajero_cobro', () => {
    crearComponente(false);
    component.agregar(component.productos()[0]);

    spyOn(ordersApi, 'crear').and.returnValue(of(ordenCreadaMock));
    const prefSpy = spyOn(paymentService, 'crearPreferenciaMercadoPago').and.returnValue(
      of({
        preferenceId: 'pref-1',
        initPoint: 'https://mp.test/checkout',
        sandboxInitPoint: 'https://mp.test/sandbox',
        checkoutUrl: 'https://mp.test/checkout',
        pagoId: 11,
        ordenId: 55
      })
    );
    const navSpy = spyOn(component as unknown as { navegarAUrl: (url: string) => void }, 'navegarAUrl');
    const confirmadoSpy = spyOn(component.confirmado, 'emit');

    component.confirmar();

    expect(prefSpy).toHaveBeenCalledWith(55, 40);
    expect(financeService.registrarVentaEnCaja).not.toHaveBeenCalled();
    expect(window.localStorage.getItem('sanpollo_cajero_cobro')).toBeNull();
    expect(window.localStorage.getItem('sanpollo_last_order')).toContain('"ordenId":55');
    expect(navSpy).toHaveBeenCalledWith('https://mp.test/checkout');
    expect(confirmadoSpy).toHaveBeenCalled();
  });

  it('si falla registrarVentaEnCaja tras confirmar pago en efectivo, avisa al cajero y emite confirmado', () => {
    crearComponente(true);
    component.agregar(component.productos()[0]);

    spyOn(ordersApi, 'crear').and.returnValue(of(ordenCreadaMock));
    spyOn(paymentService, 'iniciarPago').and.returnValue(
      of({ id: '9', orderId: '55', metodo: 'EFECTIVO_CONTRAENTREGA', monto: 40, estado: 'PENDIENTE', fechaTransaccion: '' } as PaymentTransaction)
    );
    spyOn(paymentService, 'confirmarPago').and.returnValue(
      of({ id: '9', orderId: '55', metodo: 'EFECTIVO_CONTRAENTREGA', monto: 40, estado: 'APROBADO', fechaTransaccion: '' } as PaymentTransaction)
    );
    financeService.registrarVentaEnCaja.and.returnValue(throwError(() => new Error('caja caída')));
    const confirmadoSpy = spyOn(component.confirmado, 'emit');

    component.confirmar();

    expect(notify.showError).toHaveBeenCalledWith('No se registró el ingreso en caja', jasmine.stringMatching(/manualmente en caja/));
    expect(confirmadoSpy).toHaveBeenCalled();
  });
});
