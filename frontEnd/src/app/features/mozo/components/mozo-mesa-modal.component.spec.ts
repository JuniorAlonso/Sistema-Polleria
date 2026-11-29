import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { provideHttpClientTesting } from '@angular/common/http/testing';
import { MozoMesaModalComponent } from './mozo-mesa-modal.component';
import { Order } from '../../../core/models/order.model';
import { MesaSalon } from '../mozo.types';

describe('MozoMesaModalComponent', () => {
  let fixture: ComponentFixture<MozoMesaModalComponent>;

  const mesa = (over: Partial<MesaSalon> = {}): MesaSalon => ({
    id: 1,
    numero: 1,
    nombre: 'Mesa 01',
    zona: 'SALON_PRINCIPAL',
    capacidad: 4,
    estado: 'OCUPADA',
    totalConsumo: 50,
    ...over
  });

  const comanda = (over: Partial<Order> = {}): Order => ({
    id: '10',
    codigoSeguimiento: 'POL-10',
    cliente: { nombre: 'Mesa 01', celular: '', mesaNumero: 1 },
    items: [],
    tipo: 'SALON',
    estado: 'PAGADO',
    subtotal: 50,
    costoEnvio: 0,
    descuento: 0,
    total: 50,
    createdAt: '2026-11-28T17:00:00Z',
    updatedAt: '2026-11-28T17:00:00Z',
    ...over
  });

  const render = (m: MesaSalon, c: Order | null): HTMLElement => {
    fixture = TestBed.createComponent(MozoMesaModalComponent);
    fixture.componentRef.setInput('mesa', m);
    fixture.componentRef.setInput('comandaMesa', c);
    fixture.componentRef.setInput('ahora', Date.now());
    fixture.detectChanges();
    return fixture.nativeElement as HTMLElement;
  };

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [MozoMesaModalComponent],
      providers: [provideHttpClient(), provideHttpClientTesting()]
    }).compileComponents();
  });

  it('oculta Solicitar Cobro y muestra aviso de cocina cuando el pedido sigue en cola o en preparación', () => {
    const elCola = render(mesa(), comanda({ estado: 'PAGADO' }));
    expect(elCola.textContent).not.toContain('Solicitar Cobro en Caja');
    expect(elCola.querySelector('[data-testid="mozo-estado-pendiente"]')?.textContent)
      .toContain('Pedido en cola de cocina');

    const elPrep = render(mesa(), comanda({ estado: 'EN_PREPARACION' }));
    expect(elPrep.textContent).not.toContain('Solicitar Cobro en Caja');
    expect(elPrep.querySelector('[data-testid="mozo-estado-pendiente"]')?.textContent)
      .toContain('Pedido en preparación en cocina');
  });

  it('cuando está listo pero aún no servido, muestra Servir en mesa y explica que debe servirse antes de cobrar', () => {
    const el = render(mesa(), comanda({ estado: 'LISTO_COCINA', servidoEn: undefined }));

    expect(el.textContent).toContain('Servir en mesa');
    expect(el.textContent).not.toContain('Solicitar Cobro en Caja');
    expect(el.querySelector('[data-testid="mozo-estado-pendiente"]')?.textContent)
      .toContain('pendiente de servir en mesa');
  });

  it('habilita Solicitar Cobro en Caja únicamente cuando está listo y servido en mesa', () => {
    const el = render(mesa(), comanda({ estado: 'LISTO_COCINA', servidoEn: '2026-11-28T17:10:00Z' }));

    expect(el.querySelector('[data-testid="mozo-estado-pendiente"]')).toBeNull();
    const btn = Array.from(el.querySelectorAll('button')).find(b => b.textContent?.includes('Solicitar Cobro en Caja'));
    expect(btn).toBeDefined();
    expect(btn?.disabled).toBeFalse();
  });
});
