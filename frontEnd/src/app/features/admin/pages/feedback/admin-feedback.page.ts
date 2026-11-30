import { Component, OnInit, computed, effect, inject, signal } from '@angular/core';
import { CommonModule } from '@angular/common';
import { OrdersService } from '../../../../core/services/orders.service';
import { FeedbackService } from '../../../../core/services/feedback.service';
import { NotificationService } from '../../../../core/services/notification.service';
import { ReporteIncidencia, EstadoReclamo } from '../../../../core/models/feedback.model';
import { ResolverReclamoValues } from '../../models/admin-forms';
import { mensajeError } from '../../../../core/utils/api-error';
import { FeedbackSummaryComponent } from '../../components/feedback/feedback-summary.component';
import { ClaimsListComponent } from '../../components/feedback/claims-list.component';
import { ReviewsListComponent } from '../../components/feedback/reviews-list.component';
import { ClaimResolutionModalComponent } from '../../components/feedback/claim-resolution-modal.component';
import { PhotoViewerModalComponent } from '../../components/feedback/photo-viewer-modal.component';
import { AdminLibroReclamacionesComponent } from '../../components/feedback/admin-libro-reclamaciones.component';

/** Contenedor (smart) de la pestaña FEEDBACK & RECLAMOS: reseñas y libro de reclamaciones. */
@Component({
  selector: 'app-admin-feedback-page',
  standalone: true,
  imports: [
    CommonModule,
    FeedbackSummaryComponent,
    ClaimsListComponent,
    ReviewsListComponent,
    ClaimResolutionModalComponent,
    PhotoViewerModalComponent,
    AdminLibroReclamacionesComponent
  ],
  host: { class: 'contents' },
  template: `
    <main class="flex-1 p-6 max-w-7xl mx-auto w-full space-y-6">
          <div class="flex flex-col sm:flex-row justify-between sm:items-center gap-4 bg-[#14161a] p-4 rounded-2xl border border-white/10 shadow-lg">
            <div>
              <h2 class="text-2xl font-bold text-white flex items-center gap-2">
                <span>Feedback, Reseñas & Reclamos</span>

              </h2>
              <p class="text-xs text-slate-400">Calificaciones (1-5 estrellas) y Libro de Reclamaciones con reembolso automático (:8085).</p>
            </div>
        <app-feedback-summary
          [promedioEstrellas]="feedbackService.promedioEstrellas()"
          [reseniasCount]="feedbackService.resenias().length"
          [pendientesCount]="feedbackService.reclamosPendientes().length"
        />
      </div>

      <div class="flex gap-2 border-b border-white/10 pb-2">
        <button
          type="button"
          (click)="tabActiva.set('RECLAMOS')"
          data-testid="tab-reclamos-resenias"
          [class]="tabActiva() === 'RECLAMOS'
            ? 'px-4 py-2 rounded-xl text-sm font-semibold bg-emerald-500/15 text-emerald-400 border border-emerald-500/40 shadow-sm inline-flex items-center gap-2.5 cursor-pointer transition'
            : 'px-4 py-2 rounded-xl text-sm font-semibold text-slate-400 hover:text-white bg-white/5 hover:bg-white/10 inline-flex items-center gap-2.5 cursor-pointer transition'"
        >
          <span>Reclamos & Reseñas</span>
          <span
            data-testid="badge-reclamos-pendientes"
            class="px-2 py-0.5 rounded-full bg-emerald-500 text-slate-950 font-black text-xs"
            [class.animate-pulse]="feedbackService.reclamosPendientes().length > 0"
          >
            {{ feedbackService.reclamosPendientes().length }}
          </span>
        </button>
        <button
          type="button"
          (click)="tabActiva.set('LIBRO')"
          data-testid="tab-libro-reclamaciones"
          [class]="tabActiva() === 'LIBRO'
            ? 'px-4 py-2 rounded-xl text-sm font-semibold bg-polleria-gold text-slate-900 inline-flex items-center gap-2.5 cursor-pointer transition'
            : 'px-4 py-2 rounded-xl text-sm font-semibold text-slate-400 hover:text-white bg-white/5 hover:bg-white/10 inline-flex items-center gap-2.5 cursor-pointer transition'"
        >
          <span>Libro de Reclamaciones</span>
          <span class="px-2 py-0.5 rounded-full bg-black/25 font-black text-xs">
            {{ feedbackService.hojasLibro().length }}
          </span>
        </button>
      </div>

      @if (tabActiva() === 'RECLAMOS') {
        <app-claims-list
          [reportesReclamos]="reportesReclamos()"
          [ordenes]="ordersService.orders()"
          (photoRequested)="abrirVisorFoto($event)"
          (resolveRequested)="abrirModalResolverReclamo($event)"
        />

        <app-reviews-list [resenias]="feedbackService.resenias()" />
      } @else {
        <app-admin-libro-reclamaciones
          [hojas]="feedbackService.hojasLibro()"
          (actualizar)="feedbackService.cargarHojasLibro()"
        />
      }
    </main>

    <!-- Modal: revisar y atender reclamo -->
    @if (showResolverReclamoModal() && reclamoSeleccionado(); as reclamo) {
      <app-claim-resolution-modal
        [reclamo]="reclamo"
        [ordenes]="ordersService.orders()"
        [fotoSrc]="reclamoBlobFotoUrl() ?? ''"
        [isResolviendoReclamo]="isResolviendoReclamo()"
        (closed)="cerrarModalResolverReclamo()"
        (photoRequested)="abrirVisorFoto($event)"
        (confirmed)="confirmarResolverReclamo($event)"
      />
    }

    <!-- Modal: visor de foto de evidencia -->
    @if (visorFotoUrl(); as fotoUrl) {
      <app-photo-viewer-modal [fotoUrl]="fotoUrl" (closed)="cerrarVisorFoto()" />
    }
  `
})
export class AdminFeedbackPage implements OnInit {
  readonly ordersService = inject(OrdersService);
  readonly feedbackService = inject(FeedbackService);
  readonly notify = inject(NotificationService);

  readonly tabActiva = signal<'RECLAMOS' | 'LIBRO'>('RECLAMOS');

  ngOnInit(): void {
    this.feedbackService.cargarResenias();
    this.feedbackService.cargarReportes();
    this.feedbackService.cargarHojasLibro();
  }

  // Modal de Resolver Reclamo (Fase 4)
  readonly reportesReclamos = signal<ReporteIncidencia[]>([]);
  readonly showResolverReclamoModal = signal<boolean>(false);
  readonly reclamoSeleccionado = signal<ReporteIncidencia | null>(null);
  readonly isResolviendoReclamo = signal<boolean>(false);
  readonly visorFotoUrl = signal<string | null>(null);
  readonly reclamoBlobFotoUrl = signal<string | null>(null);

  private visorPrevBlobUrl: string | null = null;
  private reclamoPrevBlobUrl: string | null = null;

  private readonly sincronizarReclamosEffect = effect(() => {
    const list = this.feedbackService.reportes();
    this.reportesReclamos.set(list);
  });

  abrirVisorFoto(url?: string): void {
    if (!url) return;
    if (this.visorPrevBlobUrl) {
      URL.revokeObjectURL(this.visorPrevBlobUrl);
      this.visorPrevBlobUrl = null;
    }
    if (!url.startsWith('http') && !url.startsWith('blob:') && !url.startsWith('data:')) {
      this.feedbackService.getEvidenciaBlobUrl(url).subscribe(blobUrl => {
        if (blobUrl) {
          this.visorPrevBlobUrl = blobUrl;
          this.visorFotoUrl.set(blobUrl);
        }
      });
    } else {
      this.visorFotoUrl.set(this.feedbackService.getFotoUrl(url));
    }
  }

  cerrarVisorFoto(): void {
    if (this.visorPrevBlobUrl) {
      URL.revokeObjectURL(this.visorPrevBlobUrl);
      this.visorPrevBlobUrl = null;
    }
    this.visorFotoUrl.set(null);
  }

  abrirModalResolverReclamo(rec: ReporteIncidencia): void {
    if (this.reclamoPrevBlobUrl) {
      URL.revokeObjectURL(this.reclamoPrevBlobUrl);
      this.reclamoPrevBlobUrl = null;
    }
    this.reclamoSeleccionado.set(rec);
    this.showResolverReclamoModal.set(true);
    this.reclamoBlobFotoUrl.set(null);

    const fotoRaw = rec.fotoEvidenciaUrl || rec.fotoUrl;
    if (!fotoRaw) return;
    if (!fotoRaw.startsWith('http') && !fotoRaw.startsWith('blob:') && !fotoRaw.startsWith('data:')) {
      this.feedbackService.getEvidenciaBlobUrl(fotoRaw).subscribe(blobUrl => {
        if (blobUrl) {
          this.reclamoPrevBlobUrl = blobUrl;
          this.reclamoBlobFotoUrl.set(blobUrl);
        }
      });
    } else {
      this.reclamoBlobFotoUrl.set(this.feedbackService.getFotoUrl(fotoRaw));
    }
  }

  cerrarModalResolverReclamo(): void {
    this.showResolverReclamoModal.set(false);
    this.reclamoSeleccionado.set(null);
    if (this.reclamoPrevBlobUrl) {
      URL.revokeObjectURL(this.reclamoPrevBlobUrl);
      this.reclamoPrevBlobUrl = null;
    }
    this.reclamoBlobFotoUrl.set(null);
  }

  confirmarResolverReclamo(valores: ResolverReclamoValues): void {
    const rec = this.reclamoSeleccionado();
    if (!rec || this.isResolviendoReclamo()) return;
    if (rec.estado === 'RESUELTO' || rec.estado === 'RECHAZADO') {
      this.notify.showWarning('Reclamo ya atendido', `El reclamo #${rec.id} ya figura como ${rec.estado}.`);
      return;
    }

    const { estadoFinal, respuestaAdmin, emitirReembolso, montoReembolso } = valores;
    this.isResolviendoReclamo.set(true);

    this.feedbackService.resolverReclamo(
      rec.id,
      respuestaAdmin!.trim(),
      !!emitirReembolso,
      emitirReembolso ? Number(montoReembolso) : undefined,
      (estadoFinal as EstadoReclamo) || 'RESUELTO'
    ).subscribe({
      next: (actualizado) => {
        this.isResolviendoReclamo.set(false);
        this.cerrarModalResolverReclamo();
        this.reportesReclamos.update(prev => prev.map(r => r.id === rec.id ? actualizado : r));
        this.notify.showSuccess(`Reclamo #${rec.id} ${actualizado.estado.toLowerCase()} con éxito.`);
      },
      error: (err) => {
        this.isResolviendoReclamo.set(false);
        this.notify.showError('No se pudo resolver el reclamo', mensajeError(err, 'Error en pasarela de pagos.'));
      }
    });
  }
}
