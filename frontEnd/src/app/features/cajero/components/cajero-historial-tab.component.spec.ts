import { ComponentFixture, TestBed } from '@angular/core/testing';
import { CajeroHistorialTabComponent } from './cajero-historial-tab.component';
import { CobroDelDia } from '../models/cajero.models';
import { EnvioSunatResponse } from '../../../core/api/facturacion-sunat-api.service';
import { BackendComprobanteResponse } from '../../../core/models/api-contracts.model';

describe('CajeroHistorialTabComponent', () => {
  let fixture: ComponentFixture<CajeroHistorialTabComponent>;
  let component: CajeroHistorialTabComponent;

  const cobro = (over: Partial<CobroDelDia> = {}): CobroDelDia => ({
    id: 1,
    fechaHora: '2026-11-23T20:00:00',
    ordenId: 'ord-123',
    codigoOrden: '123',
    clienteNombre: 'Ana',
    tipoOrden: 'SALON',
    metodo: 'EFECTIVO',
    monto: 47.2,
    referencia: 'OK',
    items: [],
    cajero: 'Caja 1',
    ...over
  });

  const envio = (over: Partial<EnvioSunatResponse> = {}): EnvioSunatResponse => ({
    ordenId: 123,
    comprobanteId: 5,
    tipo: 'BOLETA',
    serieNumero: 'B001-5',
    nombreArchivo: '20608945123-03-B001-5',
    estado: 'ACEPTADO',
    codigoRespuesta: '0',
    descripcion: 'Aceptada',
    observaciones: null,
    hash: 'h==',
    total: 47.2,
    intentos: 1,
    enviadoEn: '2026-11-23T20:01:00',
    tieneCdr: true,
    ...over
  });

  const comprobante = (over: Partial<BackendComprobanteResponse> = {}): BackendComprobanteResponse => ({
    id: 5,
    ordenId: 123,
    tipo: 'BOLETA',
    serieCorrelativo: 'B001-000005',
    clienteNombre: 'Ana',
    subtotal: 40,
    igv: 7.2,
    total: 47.2,
    estadoPagoTexto: 'PAGADO',
    emitidoEn: '2026-11-23T20:00:00',
    anulado: false,
    ...over
  });

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [CajeroHistorialTabComponent]
    }).compileComponents();
    fixture = TestBed.createComponent(CajeroHistorialTabComponent);
    component = fixture.componentInstance;
  });

  it('normaliza ord-123, muestra QR/XML/CDR cuando está ACEPTADO y emite eventos', () => {
    const qrEvents: number[] = [];
    component.verTicketSunat.subscribe(id => qrEvents.push(id));

    fixture.componentRef.setInput('cobros', [cobro()]);
    fixture.componentRef.setInput('enviosPorOrden', new Map([[123, envio()]]));
    fixture.detectChanges();

    const el = fixture.nativeElement as HTMLElement;
    expect(el.textContent).toContain('ACEPTADO');
    expect(el.textContent).toContain('QR');
    expect(el.textContent).toContain('XML');
    expect(el.textContent).toContain('CDR');

    const btnQr = Array.from(el.querySelectorAll('button')).find(b => b.textContent?.trim() === 'QR') as HTMLButtonElement;
    btnQr.click();
    expect(qrEvents).toEqual([123]);
  });

  it('oculta Enviar a SUNAT si comprobantesPorOrden indica sin comprobante o anulado', () => {
    fixture.componentRef.setInput('cobros', [
      cobro({ id: 1, ordenId: '100', codigoOrden: '100' }),
      cobro({ id: 2, ordenId: '101', codigoOrden: '101' })
    ]);
    fixture.componentRef.setInput('comprobantesPorOrden', new Map([
      [101, comprobante({ ordenId: 101, anulado: true })]
    ]));
    fixture.detectChanges();

    const text = (fixture.nativeElement as HTMLElement).textContent ?? '';
    expect(text).toContain('Sin comprobante');
    expect(text).toContain('Anulado');
    expect(text).not.toContain('Enviar a SUNAT');
  });

  it('muestra explícitamente Mercado Pago, Yape y Efectivo sin etiquetas genéricas de POS', () => {
    fixture.componentRef.setInput('cobros', [
      cobro({ id: 1, metodo: 'TARJETA' }),
      cobro({ id: 2, metodo: 'YAPE' }),
      cobro({ id: 3, metodo: 'EFECTIVO' })
    ]);
    fixture.detectChanges();

    const text = (fixture.nativeElement as HTMLElement).textContent ?? '';
    expect(text).toContain('Mercado Pago');
    expect(text).toContain('Yape');
    expect(text).toContain('Efectivo');
    expect(text).not.toContain('Tarjeta POS');
    expect(text).not.toContain('POS');
  });

  it('lista los comprobantes de hoy aunque no estén cobrados y permite enviarlos a SUNAT', () => {
    const d = new Date();
    const dd = (n: number) => String(n).padStart(2, '0');
    const hoy = `${d.getFullYear()}-${dd(d.getMonth() + 1)}-${dd(d.getDate())}`;
    const enviados: number[] = [];
    component.enviarSunat.subscribe(id => enviados.push(id));

    fixture.componentRef.setInput('cobros', []);
    fixture.componentRef.setInput('comprobantesPorOrden', new Map([
      [3, comprobante({ id: 2, ordenId: 3, serieCorrelativo: 'B001-000002', emitidoEn: `${hoy}T13:38:13`,
        estadoPagoTexto: 'COBRAR EN EFECTIVO: S/ 42.00', total: 42 })],
      [1, comprobante({ id: 1, ordenId: 1, serieCorrelativo: 'B001-000001', emitidoEn: '2020-01-01T10:00:00' })]
    ]));
    fixture.detectChanges();

    const el = fixture.nativeElement as HTMLElement;
    const filas = el.querySelectorAll('[data-testid="fila-comprobante"]');
    expect(filas.length).withContext('solo los de hoy').toBe(1);
    expect(filas[0].textContent).toContain('B001-000002');
    expect(filas[0].textContent).toContain('#POL-3');
    expect(filas[0].textContent).toContain('COBRAR EN EFECTIVO');

    const enviar = Array.from(filas[0].querySelectorAll('button')).find(b => b.textContent?.includes('Enviar a SUNAT')) as HTMLButtonElement;
    enviar.click();
    expect(enviados).toEqual([3]);

    fixture.componentRef.setInput('enviosPorOrden', new Map([[3, envio({ ordenId: 3 })]]));
    fixture.detectChanges();
    expect(filas[0].textContent).not.toContain('Enviar a SUNAT');
    expect(el.querySelector('[data-testid="fila-comprobante"]')?.textContent).toContain('ACEPTADO');
  });
});
