import { ChangeDetectionStrategy, Component, OnInit, PLATFORM_ID, computed, inject, input, output, signal } from '@angular/core';
import { CommonModule, isPlatformBrowser } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { HttpClient } from '@angular/common/http';
import { switchMap } from 'rxjs';
import { environment } from '../../../../environments/environment';
import { CurrencyPENPipe } from '../../../shared/pipes/currency-pen.pipe';
import { PaymentService } from '../../../core/services/payment.service';
import { FinanceService } from '../../../core/services/finance.service';
import { NotificationService } from '../../../core/services/notification.service';
import { OrdersApiService } from '../../../core/api/orders-api.service';
import { BackendOrdenResponse } from '../../../core/models/api-contracts.model';
import { mensajeError } from '../../../core/utils/api-error';

interface ProductoSimple {
  id: number;
  nombre: string;
  precio: number;
  disponible: boolean;
  categoria?: string;
}

interface LineaMostrador {
  producto: ProductoSimple;
  cantidad: number;
}

type MetodoPagoMostrador = 'EFECTIVO' | 'MERCADO_PAGO';

/**
 * Quick counter-sale modal: creates a RECOJO order from the SALON channel in PENDIENTE_PAGO,
 * then collects payment either by confirmed cash (CONTRAENTREGA -> APROBADO + atomic receipt/cash
 * income via registrarVentaEnCaja) or by Mercado Pago Checkout Pro.
 */
@Component({
  selector: 'app-cajero-mostrador-modal',
  standalone: true,
  imports: [CommonModule, FormsModule, CurrencyPENPipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div class="fixed inset-0 z-50 flex items-start justify-center bg-black/70 backdrop-blur-sm overflow-y-auto py-4"
         (click)="onBackdrop($event)">
      <div class="w-full max-w-3xl bg-[#14161a] rounded-2xl border border-white/10 shadow-2xl mx-4 my-auto"
           (click)="$event.stopPropagation()">

        <!-- Header -->
        <div class="flex items-center justify-between p-5 border-b border-white/10">
          <h2 class="text-base font-bold text-white">Venta en Mostrador</h2>
          <button type="button" (click)="cerrar.emit()"
            class="w-8 h-8 flex items-center justify-center rounded-xl bg-white/5 hover:bg-white/10 text-slate-400 hover:text-white cursor-pointer transition">✕</button>
        </div>

        <div class="flex flex-col lg:flex-row">

          <!-- Product menu -->
          <div class="flex-1 p-5 border-b lg:border-b-0 lg:border-r border-white/10">
            <h3 class="text-xs font-bold text-slate-400 uppercase tracking-wider mb-3">Carta</h3>
            @if (cargandoProductos()) {
              <div class="py-12 text-center text-slate-500 text-sm">Cargando carta…</div>
            } @else if (productos().length === 0) {
              <div class="py-12 text-center text-slate-500 text-sm">No hay productos disponibles.</div>
            } @else {
              <div class="grid grid-cols-2 gap-2 max-h-72 overflow-y-auto pr-1">
                @for (p of productos(); track p.id) {
                  <button type="button" (click)="agregar(p)"
                    class="relative flex items-center gap-2 p-3 rounded-xl bg-black/40 border border-white/10 hover:border-emerald-500/50 text-left transition cursor-pointer">
                    <div class="flex-1 min-w-0">
                      <p class="text-xs font-bold text-white truncate">{{ p.nombre }}</p>
                      <p class="text-[11px] text-polleria-gold font-mono">S/ {{ p.precio | number:'1.2-2' }}</p>
                    </div>
                    @if (cantidadDe(p) > 0) {
                      <span class="text-xs font-bold text-emerald-300 bg-emerald-500/20 rounded-full px-2 py-0.5 shrink-0">
                        {{ cantidadDe(p) }}
                      </span>
                    }
                  </button>
                }
              </div>
            }
          </div>

          <!-- Cart + payment -->
          <div class="w-full lg:w-80 p-5 flex flex-col gap-4">

            <!-- Cart -->
            <div>
              <h3 class="text-xs font-bold text-slate-400 uppercase tracking-wider mb-2">Pedido</h3>
              @if (lineas().length === 0) {
                <p class="text-slate-600 text-xs py-6 text-center">Selecciona productos de la carta</p>
              } @else {
                <div class="space-y-1 max-h-36 overflow-y-auto pr-1">
                  @for (l of lineas(); track l.producto.id) {
                    <div class="flex items-center gap-2">
                      <span class="flex-1 text-xs text-white truncate">{{ l.producto.nombre }}</span>
                      <div class="flex items-center gap-1">
                        <button type="button" (click)="quitar(l.producto)"
                          class="w-5 h-5 rounded-full bg-white/10 hover:bg-rose-500/30 text-white text-xs flex items-center justify-center cursor-pointer">−</button>
                        <span class="text-xs font-mono text-white w-4 text-center">{{ l.cantidad }}</span>
                        <button type="button" (click)="agregar(l.producto)"
                          class="w-5 h-5 rounded-full bg-white/10 hover:bg-emerald-500/30 text-white text-xs flex items-center justify-center cursor-pointer">+</button>
                      </div>
                      <span class="text-[11px] font-mono text-polleria-gold w-14 text-right">
                        S/ {{ l.producto.precio * l.cantidad | number:'1.2-2' }}
                      </span>
                    </div>
                  }
                </div>
              }
            </div>

            <!-- Total -->
            <div class="border-t border-white/10 pt-3 flex justify-between items-center">
              <span class="text-sm font-bold text-slate-400">TOTAL</span>
              <span class="text-xl font-black text-polleria-gold font-mono">{{ total() | currencyPEN }}</span>
            </div>

            <!-- Payment method -->
            <div>
              <h3 class="text-xs font-bold text-slate-400 uppercase tracking-wider mb-2">Método de pago</h3>
              <div class="grid grid-cols-2 gap-1.5">
                <button type="button"
                  data-testid="mostrador-metodo-efectivo"
                  (click)="metodo.set('EFECTIVO')"
                  [disabled]="!cajaAbierta()"
                  [attr.title]="cajaAbierta() ? null : 'Abre la caja para cobrar en efectivo'"
                  [class]="metodo() === 'EFECTIVO'
                    ? 'py-2 rounded-xl text-xs font-bold bg-emerald-600 text-white cursor-pointer disabled:opacity-40 disabled:cursor-not-allowed'
                    : 'py-2 rounded-xl text-xs font-bold bg-white/5 text-slate-400 hover:bg-white/10 cursor-pointer border border-white/10 disabled:opacity-40 disabled:cursor-not-allowed'">
                  Efectivo
                </button>
                <button type="button"
                  data-testid="mostrador-metodo-mercadopago"
                  (click)="metodo.set('MERCADO_PAGO')"
                  [class]="metodo() === 'MERCADO_PAGO'
                    ? 'py-2 rounded-xl text-xs font-bold bg-cyan-600 text-white cursor-pointer'
                    : 'py-2 rounded-xl text-xs font-bold bg-white/5 text-slate-400 hover:bg-white/10 cursor-pointer border border-white/10'">
                  Mercado Pago
                </button>
              </div>
            </div>

            <!-- Efectivo input -->
            @if (metodo() === 'EFECTIVO') {
              <div>
                <label class="text-xs text-slate-400 font-bold block mb-1">Efectivo recibido (S/)</label>
                <input type="number" min="0" step="0.10" [(ngModel)]="efectivoRecibidoInput"
                  class="w-full px-3 py-2 rounded-xl bg-black/40 border border-white/10 text-white font-mono text-sm focus:outline-none focus:border-emerald-400" />
                <div class="flex gap-1.5 mt-1.5">
                  <button type="button" (click)="efectivoExacto()"
                    class="px-2 py-1 rounded-lg bg-white/10 hover:bg-white/20 text-white text-xs font-bold cursor-pointer transition">Exacto</button>
                  @for (extra of [1, 5, 10, 20]; track extra) {
                    <button type="button" (click)="sumarEfectivo(extra)"
                      class="flex-1 py-1 rounded-lg bg-white/5 hover:bg-white/10 text-slate-300 text-xs cursor-pointer transition">+{{ extra }}</button>
                  }
                </div>
                @if ((efectivoRecibidoInput || 0) >= total() && total() > 0) {
                  <p class="text-xs text-emerald-300 mt-1.5 font-mono">Vuelto: S/ {{ vueltoCalculado() | number:'1.2-2' }}</p>
                }
                @if (!cajaAbierta()) {
                  <p class="text-xs font-bold text-amber-300 mt-1.5">Abre la caja para cobrar en efectivo o utiliza Mercado Pago.</p>
                }
              </div>
            }

            <!-- Mercado Pago helper -->
            @if (metodo() === 'MERCADO_PAGO') {
              <p class="text-xs text-cyan-300/90 bg-cyan-500/10 border border-cyan-500/20 rounded-xl p-2.5">
                El cliente completará el pago en Mercado Pago Checkout Pro. Al aprobarse, el pedido pasará automáticamente a cocina.
              </p>
            }

            <!-- Actions -->
            <div class="flex gap-2 pt-1">
              <button type="button" (click)="cerrar.emit()"
                class="flex-1 py-2.5 rounded-xl bg-white/5 hover:bg-white/10 text-slate-400 text-xs font-bold cursor-pointer transition border border-white/10">
                Cancelar
              </button>
              <button type="button" (click)="confirmar()" [disabled]="!esValido() || procesando()"
                class="flex-1 py-2.5 rounded-xl font-bold text-xs uppercase tracking-wider transition cursor-pointer disabled:opacity-40 disabled:cursor-not-allowed"
                [ngClass]="esValido() ? 'bg-emerald-600 hover:bg-emerald-500 text-white' : 'bg-white/5 text-slate-400'">
                {{ procesando() ? 'Procesando…' : (metodo() === 'MERCADO_PAGO' ? 'Ir a Mercado Pago' : 'Cobrar y registrar') }}
              </button>
            </div>

          </div>
        </div>
      </div>
    </div>
  `
})
export class CajeroMostradorModalComponent implements OnInit {
  readonly cajaAbierta = input<boolean>(false);
  readonly cerrar = output<void>();
  readonly confirmado = output<void>();

  private readonly http = inject(HttpClient);
  private readonly ordersApi = inject(OrdersApiService);
  private readonly paymentService = inject(PaymentService);
  private readonly financeService = inject(FinanceService);
  private readonly notify = inject(NotificationService);
  private readonly platformId = inject(PLATFORM_ID);

  readonly productos = signal<ProductoSimple[]>([]);
  readonly cargandoProductos = signal(true);
  readonly lineas = signal<LineaMostrador[]>([]);
  readonly metodo = signal<MetodoPagoMostrador>('MERCADO_PAGO');
  efectivoRecibidoInput = 0;
  readonly procesando = signal(false);

  readonly total = computed(() =>
    this.lineas().reduce((s, l) => s + l.producto.precio * l.cantidad, 0)
  );

  ngOnInit(): void {
    this.metodo.set(this.cajaAbierta() ? 'EFECTIVO' : 'MERCADO_PAGO');
    this.http.get<any[]>(`${environment.ordersApiUrl}/productos?soloDisponibles=true`).subscribe({
      next: (ps) => {
        this.productos.set((ps || []).filter(p => p.disponible !== false).map(p => ({
          id: Number(p.id),
          nombre: String(p.nombre),
          precio: Number(p.precio),
          disponible: Boolean(p.disponible),
          categoria: p.categoria
        })));
        this.cargandoProductos.set(false);
      },
      error: () => this.cargandoProductos.set(false)
    });
  }

  agregar(p: ProductoSimple): void {
    const existing = this.lineas().find(l => l.producto.id === p.id);
    if (existing) {
      this.lineas.update(ls => ls.map(l => l.producto.id === p.id ? { ...l, cantidad: l.cantidad + 1 } : l));
    } else {
      this.lineas.update(ls => [...ls, { producto: p, cantidad: 1 }]);
    }
    if (this.metodo() === 'EFECTIVO') {
      this.efectivoRecibidoInput = this.total();
    }
  }

  quitar(p: ProductoSimple): void {
    this.lineas.update(ls => ls
      .map(l => l.producto.id === p.id ? { ...l, cantidad: l.cantidad - 1 } : l)
      .filter(l => l.cantidad > 0)
    );
    if (this.metodo() === 'EFECTIVO') {
      this.efectivoRecibidoInput = this.total();
    }
  }

  cantidadDe(p: ProductoSimple): number {
    return this.lineas().find(l => l.producto.id === p.id)?.cantidad ?? 0;
  }

  efectivoExacto(): void {
    this.efectivoRecibidoInput = this.total();
  }

  sumarEfectivo(extra: number): void {
    this.efectivoRecibidoInput = (this.efectivoRecibidoInput || 0) + extra;
  }

  vueltoCalculado(): number {
    return Math.max(0, Math.round(((Number(this.efectivoRecibidoInput) || 0) - this.total()) * 100) / 100);
  }

  esValido(): boolean {
    if (this.lineas().length === 0) return false;
    if (this.metodo() === 'EFECTIVO') {
      return this.cajaAbierta() && (Number(this.efectivoRecibidoInput) || 0) >= this.total();
    }
    return true;
  }

  onBackdrop(event: MouseEvent): void {
    if (event.target === event.currentTarget) {
      this.cerrar.emit();
    }
  }

  confirmar(): void {
    if (!this.esValido() || this.procesando()) return;
    this.procesando.set(true);

    const body = {
      tipo: 'RECOJO',
      canalOrigen: 'SALON',
      estadoInicial: 'PENDIENTE_PAGO',
      nombreCliente: 'Mostrador',
      items: this.lineas().map(l => ({ productoId: l.producto.id, cantidad: l.cantidad }))
    };

    this.ordersApi.crear(body).subscribe({
      next: (dto) => {
        if (this.metodo() === 'MERCADO_PAGO') {
          this.procesarMercadoPago(dto);
        } else {
          this.procesarEfectivo(dto);
        }
      },
      error: (err) => {
        this.procesando.set(false);
        this.notify.showError('No se pudo crear el pedido', mensajeError(err, 'Intenta nuevamente.'));
      }
    });
  }

  private procesarEfectivo(dto: BackendOrdenResponse): void {
    const ordenId = Number(String(dto.id).replace(/^ord-/, ''));
    const monto = Number(dto.total);
    const codigo = `POL-${ordenId}`;
    const recibido = Number(this.efectivoRecibidoInput) || 0;
    const vuelto = this.vueltoCalculado();
    const referencia = `Mostrador efectivo (Recibido S/ ${recibido.toFixed(2)}, Vuelto S/ ${vuelto.toFixed(2)})`;

    // ContraentregaGateway opens the payment as PENDIENTE, so it must be confirmed explicitly
    // to transition to APROBADO and trigger kitchen dispatch.
    this.paymentService.iniciarPago(ordenId, monto, 'EFECTIVO_CONTRAENTREGA').pipe(
      switchMap(pago => this.paymentService.confirmarPago(Number(pago.id), referencia, 'CONTRAENTREGA'))
    ).subscribe({
      next: (confirmado) => {
        if (confirmado?.estado !== 'APROBADO') {
          this.procesando.set(false);
          this.notify.showError(
            'El pedido fue creado pero el cobro no pudo confirmarse',
            'Verifica el estado del pago antes de enviarlo a cocina.'
          );
          return;
        }
        this.financeService.registrarVentaEnCaja(
          ordenId,
          { tipo: 'BOLETA', nombre: 'Mostrador' },
          true
        ).subscribe({
          next: () => {
            this.procesando.set(false);
            this.notify.showSuccess('Venta en mostrador registrada', `Pedido #${codigo} enviado a cocina`);
            this.confirmado.emit();
          },
          error: (err) => {
            this.procesando.set(false);
            this.notify.showError(
              'No se registró el ingreso en caja',
              `El cobro del pedido #${codigo} sí se registró. Registra el ingreso de S/ ${monto.toFixed(2)} manualmente en caja. ${mensajeError(err, '')}`.trim()
            );
            this.confirmado.emit();
          }
        });
      },
      error: (err) => {
        this.procesando.set(false);
        this.notify.showError(
          'El pedido fue creado pero el cobro no pudo confirmarse',
          mensajeError(err, 'Intenta confirmar el pago desde el historial.')
        );
      }
    });
  }

  private procesarMercadoPago(dto: BackendOrdenResponse): void {
    const ordenId = Number(String(dto.id).replace(/^ord-/, ''));
    const monto = Number(dto.total);
    const codigo = `POL-${ordenId}`;

    this.paymentService.crearPreferenciaMercadoPago(ordenId, monto).subscribe({
      next: (pref) => {
        const checkoutUrl = pref.checkoutUrl || pref.sandboxInitPoint || pref.initPoint || null;
        if (!checkoutUrl) {
          this.procesando.set(false);
          this.notify.showError(
            'Mercado Pago no devolvió el enlace de pago',
            `El pedido #${codigo} quedó pendiente de pago.`
          );
          return;
        }
        if (isPlatformBrowser(this.platformId)) {
          try {
            // Only store sanpollo_last_order (never sanpollo_cajero_cobro, which is reserved for SALON tables).
            window.localStorage?.setItem('sanpollo_last_order', JSON.stringify({
              ordenId: dto.id,
              pagoId: pref.pagoId,
              code: codigo,
              codigo,
              total: monto,
              estado: dto.estado
            }));
          } catch {
            // Storage unavailable; webhook/return still verifies payment on backend.
          }
        }
        this.notify.showSuccess('Redirigiendo a Mercado Pago...');
        this.procesando.set(false);
        this.confirmado.emit();
        this.navegarAUrl(checkoutUrl);
      },
      error: (err) => {
        this.procesando.set(false);
        this.notify.showError(
          'No se pudo iniciar el pago con Mercado Pago',
          mensajeError(err, 'El pedido quedó pendiente de pago.')
        );
      }
    });
  }

  protected navegarAUrl(url: string): void {
    if (isPlatformBrowser(this.platformId)) {
      window.location.href = url;
    }
  }
}
