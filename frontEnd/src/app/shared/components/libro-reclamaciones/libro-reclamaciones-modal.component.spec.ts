import { ComponentFixture, TestBed } from '@angular/core/testing';
import { signal } from '@angular/core';
import { of } from 'rxjs';
import { LibroReclamacionesModalComponent } from './libro-reclamaciones-modal.component';
import { FeedbackService } from '../../../core/services/feedback.service';
import { EmisorPublicoService } from '../../../core/services/emisor-publico.service';

describe('LibroReclamacionesModalComponent', () => {
  let component: LibroReclamacionesModalComponent;
  let fixture: ComponentFixture<LibroReclamacionesModalComponent>;
  let feedbackSpy: jasmine.SpyObj<FeedbackService>;

  beforeEach(async () => {
    feedbackSpy = jasmine.createSpyObj('FeedbackService', ['registrarHojaReclamacion']);

    await TestBed.configureTestingModule({
      imports: [LibroReclamacionesModalComponent],
      providers: [
        { provide: FeedbackService, useValue: feedbackSpy },
        { provide: EmisorPublicoService, useValue: { emisor: signal({ ruc: '20100070970', razonSocial: 'EMPRESA WEB S.A.C.', nombreComercial: 'WEB', direccion: 'AV 1' }), cargar: () => {} } }
      ]
    }).compileComponents();

    fixture = TestBed.createComponent(LibroReclamacionesModalComponent);
    component = fixture.componentInstance;
    fixture.detectChanges();
  });

  it('muestra la razón social y el RUC del emisor SUNAT (no un RUC fijo)', () => {
    const texto = fixture.nativeElement.querySelector('[data-testid="proveedor-libro"]')?.textContent ?? '';
    expect(texto).toContain('EMPRESA WEB S.A.C.');
    expect(texto).toContain('RUC 20100070970');
    expect(texto).not.toContain('20608945123');
  });

  it('no envía si el formulario es inválido y muestra mensaje de error', () => {
    component.enviar();
    expect(feedbackSpy.registrarHojaReclamacion).not.toHaveBeenCalled();
    expect(component.errorMsg()).toContain('Completa correctamente');
  });

  it('envía hoja válida y muestra la confirmación con número', () => {
    feedbackSpy.registrarHojaReclamacion.and.returnValue(of({
      numero: 'LR-2026-000001',
      creadoEn: '2026-11-28T20:00:00',
      venceEn: '2026-12-18T20:00:00',
      email: 'cliente@example.com'
    }));

    component.form.patchValue({
      tipo: 'RECLAMO',
      nombreCompleto: 'Carlos Mendoza',
      tipoDocumento: 'DNI',
      numeroDocumento: '45678912',
      domicilio: 'Av. Los Maestros 320, Ica',
      email: 'cliente@example.com',
      telefono: '987654321',
      bienTipo: 'PRODUCTO',
      bienDescripcion: '1 Pollo a la brasa',
      detalle: 'Llegó frío',
      pedidoConsumidor: 'Reposición',
      declaracionAceptada: true
    });

    component.enviar();
    fixture.detectChanges();

    expect(feedbackSpy.registrarHojaReclamacion).toHaveBeenCalledTimes(1);
    expect(component.confirmacion()?.numero).toBe('LR-2026-000001');
  });
});
