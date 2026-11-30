import { ComponentFixture, TestBed } from '@angular/core/testing';
import { signal } from '@angular/core';
import { AdminFeedbackPage } from './admin-feedback.page';
import { FeedbackService } from '../../../../core/services/feedback.service';
import { OrdersService } from '../../../../core/services/orders.service';
import { NotificationService } from '../../../../core/services/notification.service';

describe('AdminFeedbackPage', () => {
  let component: AdminFeedbackPage;
  let fixture: ComponentFixture<AdminFeedbackPage>;
  let feedbackSpy: jasmine.SpyObj<FeedbackService>;

  beforeEach(async () => {
    feedbackSpy = jasmine.createSpyObj(
      'FeedbackService',
      ['cargarResenias', 'cargarReportes', 'cargarHojasLibro', 'responderHojaLibro'],
      {
        resenias: signal([]),
        reportes: signal([]),
        hojasLibro: signal([]),
        promedioEstrellas: signal('5.0'),
        reclamosPendientes: signal([])
      }
    );

    const ordersSpy = jasmine.createSpyObj('OrdersService', [], {
      orders: signal([])
    });
    const notifySpy = jasmine.createSpyObj('NotificationService', ['showSuccess', 'showWarning', 'showError']);

    await TestBed.configureTestingModule({
      imports: [AdminFeedbackPage],
      providers: [
        { provide: FeedbackService, useValue: feedbackSpy },
        { provide: OrdersService, useValue: ordersSpy },
        { provide: NotificationService, useValue: notifySpy }
      ]
    }).compileComponents();

    fixture = TestBed.createComponent(AdminFeedbackPage);
    component = fixture.componentInstance;
    fixture.detectChanges();
  });

  it('carga hojas del Libro de Reclamaciones y permite cambiar a la pestaña LIBRO', () => {
    expect(feedbackSpy.cargarHojasLibro).toHaveBeenCalled();
    component.tabActiva.set('LIBRO');
    fixture.detectChanges();
    expect(component.tabActiva()).toBe('LIBRO');
  });

  it('muestra la cantidad de reclamos pendientes en el badge de Reclamos & Reseñas', () => {
    const badge = fixture.nativeElement.querySelector('[data-testid="badge-reclamos-pendientes"]') as HTMLElement;
    expect(badge).toBeTruthy();
    expect(badge.textContent?.trim()).toBe('0');
  });
});
