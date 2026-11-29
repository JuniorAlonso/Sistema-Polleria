import { Component, Input, Output, EventEmitter, signal, inject } from '@angular/core';
import { CommonModule } from '@angular/common';
import { ReactiveFormsModule, FormBuilder, Validators } from '@angular/forms';
import { HojaReclamacion } from '../../../../core/models/api-contracts.model';
import { FeedbackService } from '../../../../core/services/feedback.service';

@Component({
  selector: 'app-admin-libro-reclamaciones',
  standalone: true,
  imports: [CommonModule, ReactiveFormsModule],
  template: `
    <div class="space-y-4">
      <div class="flex items-center justify-between flex-wrap gap-2">
        <span class="text-sm text-slate-400">Total: {{ hojasFiltradas().length }} reclamos</span>
        <div class="flex gap-1.5">
          @for (f of ['TODOS', 'PENDIENTE', 'RESPONDIDO']; track f) {
            <button type="button" (click)="filtroEstado.set($any(f))"
              [class]="filtroEstado() === f
                ? 'px-3 py-1 rounded-lg text-xs font-semibold bg-polleria-gold text-slate-900'
                : 'px-3 py-1 rounded-lg text-xs text-slate-400 bg-white/5 hover:text-white'">
              {{ f }}
            </button>
          }
        </div>
      </div>

      <div class="bg-white/5 rounded-xl divide-y divide-white/5">
        @if (hojasFiltradas().length === 0) {
          <div class="p-8 text-center text-slate-500">
            <p>No hay reclamos registrados</p>
            <p class="text-xs mt-1">Los reclamos enviados por los clientes aparecerán aquí automáticamente en tiempo real.</p>
          </div>
        }
        @for (h of hojasFiltradas(); track h.id) {
          <div [class]="'p-4 hover:bg-white/5 transition border-l-4 ' + borderClass(h)">
            <div class="flex items-start justify-between gap-4">
              <div class="flex-1 min-w-0">
                <div class="flex items-center gap-2 flex-wrap">
                  <span class="font-mono text-sm text-polleria-gold font-bold">{{ h.numero }}</span>
                  <span [class]="h.tipo === 'RECLAMO' ? 'px-2 py-0.5 rounded text-xs bg-red-500/20 text-red-300' : 'px-2 py-0.5 rounded text-xs bg-yellow-500/20 text-yellow-300'">{{ h.tipo }}</span>
                  <span [class]="h.estado === 'RESPONDIDO' ? 'px-2 py-0.5 rounded text-xs bg-green-500/20 text-green-300' : 'px-2 py-0.5 rounded text-xs bg-orange-500/20 text-orange-300'">{{ h.estado }}</span>
                  <span class="px-2 py-0.5 rounded text-[11px] bg-white/5 text-slate-300">{{ estadoCopia(h) }}</span>
                  @if (h.estado === 'RESPONDIDO') {
                    <span class="px-2 py-0.5 rounded text-[11px] bg-white/5 text-slate-300">{{ h.respuestaEnviadaEn ? 'Respuesta enviada' : 'Respuesta pendiente' }}</span>
                  }
                </div>
                <p class="text-sm text-white mt-1">{{ h.nombreCompleto }}</p>
                <p class="text-xs text-slate-400">{{ h.email }} · {{ h.telefono }}</p>
                <p class="text-xs text-slate-500 mt-1 line-clamp-2">{{ h.detalle }}</p>
              </div>
              <div class="text-right shrink-0">
                <p class="text-xs text-slate-400">{{ h.creadoEn | date:'dd/MM/yy' }}</p>
                @if (h.estado === 'PENDIENTE') {
                  <p class="text-xs mt-1" [class.text-red-400]="diasRestantes(h) <= 3" [class.text-yellow-400]="diasRestantes(h) > 3 && diasRestantes(h) <= 7" [class.text-slate-400]="diasRestantes(h) > 7">
                    {{ diasRestantes(h) }} días
                  </p>
                }
                <button (click)="seleccionar(h)"
                  class="mt-2 px-3 py-1 text-xs bg-polleria-gold/20 text-polleria-gold rounded-lg hover:bg-polleria-gold/30 transition">
                  {{ h.estado === 'PENDIENTE' ? 'Responder' : 'Ver' }}
                </button>
              </div>
            </div>
          </div>
        }
      </div>
    </div>

    <!-- Modal detalle/respuesta -->
    @if (seleccionada()) {
      <div class="fixed inset-0 z-50 flex items-center justify-center p-4 bg-black/70" (click)="seleccionada.set(null)">
        <div class="bg-[#1a1b1f] border border-white/10 rounded-2xl w-full max-w-2xl max-h-[90vh] overflow-y-auto p-6" (click)="$event.stopPropagation()">
          <div class="flex justify-between items-start mb-4">
            <h3 class="text-lg font-bold text-white">{{ seleccionada()!.numero }}</h3>
            <button (click)="seleccionada.set(null)" class="text-slate-400 hover:text-white">✕</button>
          </div>
          <div class="space-y-2 text-sm text-slate-300 mb-4">
            <p><span class="text-slate-500">Cliente:</span> {{ seleccionada()!.nombreCompleto }} ({{ seleccionada()!.tipoDocumento }}: {{ seleccionada()!.numeroDocumento }})</p>
            <p><span class="text-slate-500">Correo:</span> {{ seleccionada()!.email }}</p>
            <p><span class="text-slate-500">Domicilio:</span> {{ seleccionada()!.domicilio }}</p>
            <p><span class="text-slate-500">Bien:</span> {{ seleccionada()!.bienTipo }} – {{ seleccionada()!.bienDescripcion }}</p>
            @if (seleccionada()!.montoReclamado) {
              <p><span class="text-slate-500">Monto:</span> S/ {{ seleccionada()!.montoReclamado }}</p>
            }
            <p><span class="text-slate-500">Detalle:</span> {{ seleccionada()!.detalle }}</p>
            <p><span class="text-slate-500">Pedido:</span> {{ seleccionada()!.pedidoConsumidor }}</p>
          </div>

          @if (seleccionada()!.estado === 'PENDIENTE') {
            <form [formGroup]="respForm" (ngSubmit)="enviarRespuesta()">
              <label class="text-xs text-slate-400 mb-1 block">Respuesta del proveedor *</label>
              <textarea formControlName="respuesta" rows="4" placeholder="Escriba la respuesta oficial..."
                class="w-full bg-white/5 border border-white/10 rounded-lg px-3 py-2 text-white text-sm focus:outline-none focus:border-polleria-gold resize-none mb-3"></textarea>
              @if (respError()) {
                <p class="text-red-400 text-xs mb-2">{{ respError() }}</p>
              }
              <div class="flex gap-3 justify-end">
                <button type="button" (click)="seleccionada.set(null)" class="px-4 py-2 text-sm border border-white/10 text-slate-400 rounded-lg">Cancelar</button>
                <button type="submit" [disabled]="respondiendo()"
                  class="px-5 py-2 text-sm font-bold bg-polleria-gold text-slate-900 rounded-lg disabled:opacity-50">
                  {{ respondiendo() ? 'Enviando...' : 'Enviar Respuesta' }}
                </button>
              </div>
            </form>
          } @else {
            <div class="bg-white/5 rounded-xl p-4">
              <p class="text-xs text-slate-400 mb-1">Respondido por {{ seleccionada()!.respondidoPor }} el {{ seleccionada()!.respondidoEn | date:'dd/MM/yyyy' }}</p>
              <p class="text-sm text-slate-300">{{ seleccionada()!.respuesta }}</p>
            </div>
          }
        </div>
      </div>
    }
  `
})
export class AdminLibroReclamacionesComponent {
  @Input() hojas: HojaReclamacion[] = [];
  @Output() actualizar = new EventEmitter<void>();

  private readonly fb = inject(FormBuilder);
  private readonly feedbackSvc = inject(FeedbackService);

  readonly filtroEstado = signal<'TODOS' | 'PENDIENTE' | 'RESPONDIDO'>('TODOS');
  readonly seleccionada = signal<HojaReclamacion | null>(null);
  readonly respondiendo = signal(false);
  readonly respError = signal('');

  hojasFiltradas(): HojaReclamacion[] {
    const f = this.filtroEstado();
    return f === 'TODOS' ? this.hojas : this.hojas.filter(h => h.estado === f);
  }

  borderClass(h: HojaReclamacion): string {
    if (h.estado === 'RESPONDIDO') return 'border-l-green-500';
    const dias = this.diasRestantes(h);
    if (dias <= 3) return 'border-l-red-500';
    if (dias <= 7) return 'border-l-yellow-500';
    return 'border-l-white/10';
  }

  estadoCopia(h: HojaReclamacion): string {
    if (h.copiaEnviadaEn) return 'Copia enviada';
    return h.copiaIntentos >= 5 ? 'Copia no enviada' : 'Copia pendiente';
  }

  respForm = this.fb.group({
    respuesta: ['', [Validators.required, Validators.maxLength(4000)]]
  });

  seleccionar(h: HojaReclamacion): void { this.seleccionada.set(h); this.respError.set(''); }

  enviarRespuesta(): void {
    if (this.respForm.invalid) return;
    this.respondiendo.set(true);
    const id = this.seleccionada()!.id;
    this.feedbackSvc.responderHojaLibro(id, this.respForm.value.respuesta!).subscribe({
      next: () => {
        this.seleccionada.set(null);
        this.respondiendo.set(false);
        this.actualizar.emit();
      },
      error: (err) => {
        this.respError.set(err?.error?.error ?? 'Error al enviar respuesta');
        this.respondiendo.set(false);
      }
    });
  }

  diasRestantes(h: HojaReclamacion): number {
    if (!h.venceEn) return 0;
    const diff = new Date(h.venceEn).getTime() - Date.now();
    return Math.max(0, Math.ceil(diff / (1000 * 60 * 60 * 24)));
  }
}
