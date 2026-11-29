import { Component, Output, EventEmitter, inject, signal } from '@angular/core';
import { CommonModule } from '@angular/common';
import { ReactiveFormsModule, FormBuilder, Validators } from '@angular/forms';
import { FeedbackService } from '../../../core/services/feedback.service';
import { EmisorPublicoService } from '../../../core/services/emisor-publico.service';
import { HojaConfirmacionResponse } from '../../../core/models/api-contracts.model';

@Component({
  selector: 'app-libro-reclamaciones-modal',
  standalone: true,
  imports: [CommonModule, ReactiveFormsModule],
  template: `
    <div class="fixed inset-0 z-50 flex items-center justify-center p-4 bg-black/70 backdrop-blur-sm" (click)="onBackdrop($event)">
      <div class="bg-[#1a1b1f] border border-white/10 rounded-2xl w-full max-w-2xl max-h-[90vh] overflow-y-auto shadow-2xl" (click)="$event.stopPropagation()">

        @if (!confirmacion()) {
          <!-- FORMULARIO -->
          <div class="p-6">
            <div class="flex justify-between items-start mb-4">
              <div>
                <h2 class="text-xl font-bold text-white uppercase tracking-wide">Libro de Reclamaciones Virtual</h2>
                <p class="text-xs text-slate-400 mt-1" data-testid="proveedor-libro">{{ emisor().razonSocial }} · RUC {{ emisor().ruc }} · Av. Los Maestros 450, Ica</p>
              </div>
              <button (click)="closed.emit()" class="text-slate-400 hover:text-white p-1">✕</button>
            </div>

            @if (errorMsg()) {
              <div class="mb-4 p-3 bg-red-500/20 border border-red-500/40 rounded-lg text-red-300 text-sm">{{ errorMsg() }}</div>
            }

            <form [formGroup]="form" (ngSubmit)="enviar()">
              <!-- Tipo -->
              <div class="flex gap-3 mb-5">
                <button type="button" (click)="form.patchValue({tipo:'RECLAMO'})"
                  [class]="form.value.tipo==='RECLAMO' ? 'flex-1 p-3 rounded-xl border-2 border-polleria-gold bg-polleria-gold/10 text-left' : 'flex-1 p-3 rounded-xl border-2 border-white/10 text-left hover:border-white/30'">
                  <div class="font-bold text-sm" [class.text-polleria-gold]="form.value.tipo==='RECLAMO'">🔴 RECLAMO</div>
                  <div class="text-xs text-slate-400">Disconformidad con el producto o servicio</div>
                </button>
                <button type="button" (click)="form.patchValue({tipo:'QUEJA'})"
                  [class]="form.value.tipo==='QUEJA' ? 'flex-1 p-3 rounded-xl border-2 border-polleria-gold bg-polleria-gold/10 text-left' : 'flex-1 p-3 rounded-xl border-2 border-white/10 text-left hover:border-white/30'">
                  <div class="font-bold text-sm" [class.text-polleria-gold]="form.value.tipo==='QUEJA'">🟡 QUEJA</div>
                  <div class="text-xs text-slate-400">Malestar o descontento respecto a la atención</div>
                </button>
              </div>

              <!-- Datos personales -->
              <div class="space-y-3">
                <div>
                  <label class="text-xs text-slate-400 mb-1 block">Nombre completo *</label>
                  <input formControlName="nombreCompleto" placeholder="Ej: María Pérez Quispe"
                    class="w-full bg-white/5 border border-white/10 rounded-lg px-3 py-2 text-white text-sm focus:outline-none focus:border-polleria-gold">
                </div>
                <div class="grid grid-cols-2 gap-3">
                  <div>
                    <label class="text-xs text-slate-400 mb-1 block">Tipo de documento *</label>
                    <select formControlName="tipoDocumento" class="w-full bg-[#1a1b1f] border border-white/10 rounded-lg px-3 py-2 text-white text-sm focus:outline-none focus:border-polleria-gold">
                      <option value="DNI">DNI (8 dígitos)</option>
                      <option value="CE">Carné de Extranjería</option>
                      <option value="PAS">Pasaporte</option>
                    </select>
                  </div>
                  <div>
                    <label class="text-xs text-slate-400 mb-1 block">Número de documento *</label>
                    <input formControlName="numeroDocumento" placeholder="Ej: 75342678"
                      class="w-full bg-white/5 border border-white/10 rounded-lg px-3 py-2 text-white text-sm focus:outline-none focus:border-polleria-gold">
                  </div>
                </div>
                <div>
                  <label class="text-xs text-slate-400 mb-1 block">Domicilio *</label>
                  <input formControlName="domicilio" placeholder="Av. / Calle / Distrito"
                    class="w-full bg-white/5 border border-white/10 rounded-lg px-3 py-2 text-white text-sm focus:outline-none focus:border-polleria-gold">
                </div>
                <div class="grid grid-cols-2 gap-3">
                  <div>
                    <label class="text-xs text-slate-400 mb-1 block">Correo electrónico *</label>
                    <input formControlName="email" type="email" placeholder="correo@ejemplo.com"
                      class="w-full bg-white/5 border border-white/10 rounded-lg px-3 py-2 text-white text-sm focus:outline-none focus:border-polleria-gold">
                  </div>
                  <div>
                    <label class="text-xs text-slate-400 mb-1 block">Teléfono *</label>
                    <input formControlName="telefono" placeholder="987654321"
                      class="w-full bg-white/5 border border-white/10 rounded-lg px-3 py-2 text-white text-sm focus:outline-none focus:border-polleria-gold">
                  </div>
                </div>
                <div class="flex items-center gap-2">
                  <input type="checkbox" formControlName="esMenorDeEdad" id="menor" class="accent-polleria-gold">
                  <label for="menor" class="text-xs text-slate-300">El consumidor es menor de edad</label>
                </div>
                @if (form.value.esMenorDeEdad) {
                  <div>
                    <label class="text-xs text-slate-400 mb-1 block">Nombre del apoderado *</label>
                    <input formControlName="apoderado" placeholder="Nombre completo del apoderado"
                      class="w-full bg-white/5 border border-white/10 rounded-lg px-3 py-2 text-white text-sm focus:outline-none focus:border-polleria-gold">
                  </div>
                }
              </div>

              <!-- Bien contratado -->
              <div class="mt-4 space-y-3">
                <div class="grid grid-cols-3 gap-3">
                  <div>
                    <label class="text-xs text-slate-400 mb-1 block">Bien contratado *</label>
                    <select formControlName="bienTipo" class="w-full bg-[#1a1b1f] border border-white/10 rounded-lg px-3 py-2 text-white text-sm focus:outline-none focus:border-polleria-gold">
                      <option value="PRODUCTO">Producto</option>
                      <option value="SERVICIO">Servicio</option>
                    </select>
                  </div>
                  <div>
                    <label class="text-xs text-slate-400 mb-1 block">Monto reclamado (S/)</label>
                    <input formControlName="montoReclamado" type="number" min="0" step="0.01" placeholder="0.00"
                      class="w-full bg-white/5 border border-white/10 rounded-lg px-3 py-2 text-white text-sm focus:outline-none focus:border-polleria-gold">
                  </div>
                  <div>
                    <label class="text-xs text-slate-400 mb-1 block">N° de pedido (opcional)</label>
                    <input formControlName="numeroPedido" placeholder="Ej: ORD-123"
                      class="w-full bg-white/5 border border-white/10 rounded-lg px-3 py-2 text-white text-sm focus:outline-none focus:border-polleria-gold">
                  </div>
                </div>
                <div>
                  <label class="text-xs text-slate-400 mb-1 block">Descripción del producto o servicio *</label>
                  <input formControlName="bienDescripcion" placeholder="Ej: 1 Pollo a la brasa + papas + gaseosa"
                    class="w-full bg-white/5 border border-white/10 rounded-lg px-3 py-2 text-white text-sm focus:outline-none focus:border-polleria-gold">
                </div>
                <div>
                  <label class="text-xs text-slate-400 mb-1 block">Detalle del reclamo o queja *</label>
                  <textarea formControlName="detalle" rows="3" placeholder="Describe detalladamente los hechos..."
                    class="w-full bg-white/5 border border-white/10 rounded-lg px-3 py-2 text-white text-sm focus:outline-none focus:border-polleria-gold resize-none"></textarea>
                </div>
                <div>
                  <label class="text-xs text-slate-400 mb-1 block">Pedido del consumidor *</label>
                  <textarea formControlName="pedidoConsumidor" rows="2" placeholder="¿Qué solución solicitas?"
                    class="w-full bg-white/5 border border-white/10 rounded-lg px-3 py-2 text-white text-sm focus:outline-none focus:border-polleria-gold resize-none"></textarea>
                </div>
              </div>

              <!-- Honeypot -->
              <input formControlName="website" style="display:none" tabindex="-1" autocomplete="off">

              <!-- Declaración -->
              <div class="mt-4 flex items-start gap-2">
                <input type="checkbox" formControlName="declaracionAceptada" id="decl" class="accent-polleria-gold mt-0.5 shrink-0">
                <label for="decl" class="text-xs text-slate-300">Declaro que los datos consignados son verídicos y autorizo el envío del estado de la constancia y respuesta al correo electrónico indicado.</label>
              </div>

              <div class="mt-5 flex gap-3 justify-end">
                <button type="button" (click)="closed.emit()" class="px-4 py-2 text-sm text-slate-400 hover:text-white border border-white/10 rounded-lg">Cancelar</button>
                <button type="submit" [disabled]="enviando()"
                  class="px-5 py-2 text-sm font-bold bg-polleria-gold text-slate-900 rounded-lg hover:bg-yellow-400 disabled:opacity-50 disabled:cursor-not-allowed">
                  {{ enviando() ? 'Enviando...' : 'REGISTRAR HOJA' }}
                </button>
              </div>
            </form>
          </div>
        } @else {
          <!-- CONFIRMACIÓN -->
          <div class="p-8 text-center">
            <div class="text-5xl mb-4">✅</div>
            <h3 class="text-xl font-bold text-white mb-2">Hoja Registrada</h3>
            <p class="text-polleria-gold text-2xl font-mono font-bold mb-1">{{ confirmacion()!.numero }}</p>
            <p class="text-slate-400 text-sm mb-4">Se enviará una copia a <span class="text-white">{{ confirmacion()!.email }}</span></p>
            <div class="bg-white/5 rounded-xl p-4 text-sm text-slate-300 space-y-1 mb-6 text-left">
              <p>📅 Registrado: {{ confirmacion()!.creadoEn | date:'dd/MM/yyyy HH:mm' }}</p>
              <p>⏰ Plazo máximo de respuesta: {{ confirmacion()!.venceEn | date:'dd/MM/yyyy' }}</p>
            </div>
            <div class="flex gap-3 justify-center">
              <button (click)="imprimir()" class="px-4 py-2 text-sm border border-white/20 text-slate-300 rounded-lg hover:text-white">🖨️ Imprimir</button>
              <button (click)="closed.emit()" class="px-5 py-2 text-sm font-bold bg-polleria-gold text-slate-900 rounded-lg hover:bg-yellow-400">Cerrar</button>
            </div>
          </div>
        }
      </div>
    </div>
  `
})
export class LibroReclamacionesModalComponent {
  @Output() closed = new EventEmitter<void>();

  private readonly fb = inject(FormBuilder);
  private readonly feedbackSvc = inject(FeedbackService);
  private readonly emisorPublico = inject(EmisorPublicoService);
  /** Mismo proveedor (RUC y razón social) que las boletas SUNAT. */
  protected readonly emisor = this.emisorPublico.emisor;

  constructor() {
    this.emisorPublico.cargar();
  }

  readonly enviando = signal(false);
  readonly errorMsg = signal('');
  readonly confirmacion = signal<HojaConfirmacionResponse | null>(null);

  form = this.fb.group({
    tipo:               ['RECLAMO', Validators.required],
    nombreCompleto:     ['', [Validators.required, Validators.maxLength(150)]],
    tipoDocumento:      ['DNI', Validators.required],
    numeroDocumento:    ['', [Validators.required, Validators.minLength(6), Validators.maxLength(15)]],
    domicilio:          ['', [Validators.required, Validators.maxLength(250)]],
    email:              ['', [Validators.required, Validators.email, Validators.maxLength(150)]],
    telefono:           ['', [Validators.required, Validators.minLength(7), Validators.maxLength(15)]],
    esMenorDeEdad:      [false],
    apoderado:          [''],
    bienTipo:           ['PRODUCTO', Validators.required],
    bienDescripcion:    ['', [Validators.required, Validators.maxLength(250)]],
    montoReclamado:     [null as number | null],
    numeroPedido:       [''],
    detalle:            ['', [Validators.required, Validators.maxLength(2000)]],
    pedidoConsumidor:   ['', [Validators.required, Validators.maxLength(1000)]],
    declaracionAceptada:[false, Validators.requiredTrue],
    website:            [''],
  });

  enviar(): void {
    if (this.form.invalid) {
      this.form.markAllAsTouched();
      this.errorMsg.set('Completa correctamente todos los campos obligatorios.');
      return;
    }
    if (this.form.value.esMenorDeEdad && !this.form.value.apoderado?.trim()) {
      this.errorMsg.set('Debe indicar el nombre del apoderado para consumidores menores de edad.');
      return;
    }
    this.enviando.set(true);
    this.errorMsg.set('');
    this.feedbackSvc.registrarHojaReclamacion(this.form.value as any).subscribe({
      next: (resp) => { this.confirmacion.set(resp); this.enviando.set(false); },
      error: (err) => {
        this.errorMsg.set(err?.error?.error ?? 'Error al registrar. Intente nuevamente.');
        this.enviando.set(false);
      }
    });
  }

  imprimir(): void { window.print(); }

  onBackdrop(e: MouseEvent): void {
    if ((e.target as HTMLElement) === e.currentTarget) this.closed.emit();
  }
}
