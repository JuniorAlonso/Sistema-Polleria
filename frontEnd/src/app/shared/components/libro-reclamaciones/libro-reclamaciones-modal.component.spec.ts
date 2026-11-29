import { ComponentFixture, TestBed } from '@angular/core/testing';
import { of } from 'rxjs';
import { LibroReclamacionesModalComponent } from './libro-reclamaciones-modal.component';
import { FeedbackService } from '../../../core/services/feedback.service';

describe('LibroReclamacionesModalComponent', () => {
  let component: LibroReclamacionesModalComponent;
  let fixture: ComponentFixture<LibroReclamacionesModalComponent>;
  let feedbackSpy: jasmine.SpyObj<FeedbackService>;

  beforeEach(async () => {
    feedbackSpy = jasmine.createSpyObj('FeedbackService', ['registrarHojaReclamacion']);

    await TestBed.configureTestingModule({
      imports: [LibroReclamacionesModalComponent],
      providers: [{ provide: FeedbackService, useValue: feedbackSpy }]
    }).compileComponents();

    fixture = TestBed.createComponent(LibroReclamacionesModalComponent);
    component = fixture.componentInstance;
    fixture.detectChanges();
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
