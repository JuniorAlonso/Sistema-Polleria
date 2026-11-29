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
import { BackendComprobanteResponse, BackendOrdenResponse } from '../../../core/models/api-contracts.model';
import { Order } from '../../../core/models/order.model';
import { TicketComprobanteVista } from './cajero-ticket-modal.component';
import { CajeroDatosFiscalesComponent } from './cajero-datos-fiscales.component';
import { DatosFiscales, consumidorFinal, motivoDatosFiscalesInvalidos } from '../models/datos-fiscales';
import { mensajeError } from '../../../core/utils/api-error';

interface ProductoSimple {
  id: number;
  nombre: string;
  precio: number;
  disponible: boolean;
  categoria?: string;
  stock?: number | null;
}

interface LineaMostrador {
  producto: ProductoSimple;
  cantidad: number;
}

interface CategoriaTab {
  key: string;
  label: string;
  count: number;
}

type MetodoPagoMostrador = 'EFECTIVO' | 'MERCADO_PAGO';

const CATEGORIA_ORDEN: Record<string, number> = {
  POLLOS: 1,
  COMBO: 2,
  PARRILLA: 3,
  GUARNICION: 4,
  BEBIDA: 5,
  PROMOCION: 6,
  POSTRE: 7
};

const CATEGORIA_LABELS: Record<string, string> = {
  POLLOS: 'Pollos',
  POLLO_ENTERO: 'Pollos',
  MEDIO_POLLO: 'Pollos',
  CUARTO_POLLO: 'Pollos',
  COMBO: 'Combos',
  PARRILLA: 'Parrillas',
  GUARNICION: 'Guarniciones',
  BEBIDA: 'Bebidas',
  PROMOCION: 'Promociones',
  POSTRE: 'Postres'
};

function normalizarTexto(valor: string): string {
  return valor
    .normalize('NFD')
    .replace(/[\u0300-\u036f]/g, '')
    .toLowerCase()
    .trim();
}

function claveCategoria(categoria?: string): string {
  if (!categoria) return 'OTROS';
  const upper = categoria.toUpperCase();
  if (upper === 'POLLO_ENTERO' || upper === 'MEDIO_POLLO' || upper === 'CUARTO_POLLO') {
    return 'POLLOS';
  }
  return upper;
}

function etiquetaCategoria(categoria?: string): string {
  if (!categoria) return 'Otros';
  const upper = categoria.toUpperCase();
  return CATEGORIA_LABELS[upper] || categoria;
}

/**
 * Ergonomic counter-sale modal: creates a RECOJO order from the SALON channel in PENDIENTE_PAGO,
 * then collects payment either by confirmed cash (CONTRAENTREGA -> APROBADO + atomic receipt/cash
 * income via registrarVentaEnCaja) or by Mercado Pago Checkout Pro.
 */
@Component({
  selector: 'app-cajero-mostrador-modal',
  standalone: true,
  imports: [CommonModule, FormsModule, CurrencyPENPipe, CajeroDatosFiscalesComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: {
    '(document:keydown.escape)': 'onEscape()'
  },
  template: `
    <div class="fixed inset-0 z-50 flex items-center justify-center bg-black/75 backdrop-blur-sm p-3 sm:p-5"
         (click)="onBackdrop($event)">
      <div class="w-full max-w-5xl max-h-[92vh] lg:h-[88vh] bg-[#14161a] rounded-2xl border border-white/15 shadow-2xl flex flex-col overflow-hidden"
           (click)="$event.stopPropagation()">

        <!-- Header -->
        <div class="flex items-center justify-between gap-3 px-5 py-3.5 border-b border-white/10 bg-black/30 shrink-0">
          <div class="flex flex-wrap items-center gap-2.5">
            <h2 class="text-base sm:text-lg font-bold text-white tracking-tight">Venta en Mostrador</h2>
            @if (totalUnidades() > 0) {
              <span class="px-2.5 py-0.5 rounded-full bg-emerald-500/20 border border-emerald-500/30 text-emerald-300 text-xs font-bold font-mono">
                {{ totalUnidades() }} {{ totalUnidades() === 1 ? 'ítem' : 'ítems' }}
              </span>
            }
            <span class="px-2.5 py-0.5 rounded-full text-[11px] font-bold border"
              [ngClass]="cajaAbierta()
                ? 'bg-emerald-500/10 border-emerald-500/30 text-emerald-300'
                : 'bg-amber-500/10 border-amber-500/30 text-amber-300'">
              {{ cajaAbierta() ? 'Caja abierta' : 'Caja cerrada' }}
            </span>
          </div>
          <button type="button" (click)="cerrar.emit()" [disabled]="procesando()"
            aria-label="Cerrar venta en mostrador"
            class="w-8 h-8 flex items-center justify-center rounded-xl bg-white/5 hover:bg-white/15 text-slate-400 hover:text-white cursor-pointer transition disabled:opacity-40">
            ✕
          </button>
        </div>

        <!-- Body -->
        <div class="flex-1 min-h-0 flex flex-col lg:flex-row">

          <!-- Left: Fast Menu Catalog -->
          <div class="flex-1 min-w-0 min-h-0 flex flex-col p-4 sm:p-5 border-b lg:border-b-0 lg:border-r border-white/10 gap-3">
            <!-- Search + Category pills -->
            <div class="space-y-2.5 shrink-0">
              <div class="relative">
                <svg class="w-4 h-4 text-slate-400 absolute left-3.5 top-1/2 -translate-y-1/2 pointer-events-none" fill="none" stroke="currentColor" viewBox="0 0 24 24">
                  <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="M21 21l-6-6m2-5a7 7 0 11-14 0 7 7 0 0114 0z"/>
                </svg>
                <input
                  type="text"
                  data-testid="mostrador-buscar"
                  [ngModel]="busqueda()"
                  (ngModelChange)="busqueda.set($event)"
                  placeholder="Buscar plato, combo, parrilla o bebida..."
                  class="w-full pl-10 pr-9 py-2.5 rounded-xl bg-black/50 border border-white/10 text-sm text-white placeholder:text-slate-500 focus:outline-none focus:border-emerald-400 transition"
                />
                @if (busqueda()) {
                  <button type="button" (click)="busqueda.set('')" aria-label="Limpiar búsqueda"
                    class="absolute right-2.5 top-1/2 -translate-y-1/2 w-6 h-6 rounded-lg bg-white/5 hover:bg-white/15 text-slate-400 hover:text-white text-xs flex items-center justify-center cursor-pointer">
                    ✕
                  </button>
                }
              </div>

              @if (categorias().length > 1) {
                <div class="flex flex-wrap items-center gap-1.5">
                  <button type="button"
                    (click)="categoriaActiva.set('TODOS')"
                    [class]="categoriaActiva() === 'TODOS'
                      ? 'px-3 py-1.5 rounded-full text-xs font-bold bg-emerald-600 text-white shrink-0 cursor-pointer transition'
                      : 'px-3 py-1.5 rounded-full text-xs font-semibold bg-white/5 text-slate-300 hover:bg-white/10 border border-white/10 shrink-0 cursor-pointer transition'">
                    Todos ({{ productos().length }})
                  </button>
                  @for (cat of categorias(); track cat.key) {
                    <button type="button"
                      (click)="categoriaActiva.set(cat.key)"
                      [class]="categoriaActiva() === cat.key
                        ? 'px-3 py-1.5 rounded-full text-xs font-bold bg-emerald-600 text-white shrink-0 cursor-pointer transition'
                        : 'px-3 py-1.5 rounded-full text-xs font-semibold bg-white/5 text-slate-300 hover:bg-white/10 border border-white/10 shrink-0 cursor-pointer transition'">
                      {{ cat.label }} ({{ cat.count }})
                    </button>
                  }
                </div>
              }
            </div>

            <!-- Product Grid -->
            @if (cargandoProductos()) {
              <div class="grid grid-cols-2 xl:grid-cols-3 gap-2.5 flex-1 overflow-y-auto pr-1">
                @for (n of [1, 2, 3, 4, 5, 6]; track n) {
                  <div class="h-24 rounded-xl bg-white/5 border border-white/10 animate-pulse p-3 space-y-2">
                    <div class="h-3 w-16 rounded bg-white/10"></div>
                    <div class="h-4 w-3/4 rounded bg-white/10"></div>
                    <div class="h-4 w-20 rounded bg-white/10"></div>
                  </div>
                }
              </div>
            } @else if (productos().length === 0) {
              <div class="flex-1 flex flex-col items-center justify-center text-center py-10 text-slate-500 text-sm">
                No hay productos disponibles en este momento.
              </div>
            } @else if (productosFiltrados().length === 0) {
              <div class="flex-1 flex flex-col items-center justify-center text-center py-10 space-y-3">
                <p class="text-slate-400 text-sm">No se encontraron productos con ese filtro.</p>
                <button type="button" (click)="limpiarFiltros()"
                  class="px-4 py-2 rounded-xl bg-white/10 hover:bg-white/15 text-white text-xs font-bold cursor-pointer transition">
                  Limpiar filtros
                </button>
              </div>
            } @else {
              <div class="grid grid-cols-2 xl:grid-cols-3 gap-2.5 flex-1 min-h-0 overflow-y-auto pr-1 content-start">
                @for (p of productosFiltrados(); track p.id) {
                  @let qty = cantidadDe(p);
                  <div
                    role="button"
                    tabindex="0"
                    (click)="agregar(p)"
                    (keydown.enter)="agregar(p)"
                    (keydown.space)="$event.preventDefault(); agregar(p)"
                    class="group relative flex flex-col justify-between gap-2.5 p-3.5 rounded-xl border text-left transition-all duration-150 active:scale-[0.98] cursor-pointer select-none"
                    [ngClass]="qty > 0
                      ? 'bg-emerald-950/35 border-emerald-500/60 shadow-lg shadow-emerald-950/40'
                      : 'bg-black/40 border-white/10 hover:border-emerald-500/45 hover:bg-black/55'"
                  >
                    <div class="space-y-1">
                      <div class="flex items-center justify-between gap-2">
                        <span class="text-[10px] font-bold uppercase tracking-wider text-slate-400 truncate">
                          {{ etiquetaDe(p) }}
                        </span>
                        @if (p.stock !== null && p.stock !== undefined) {
                          <span class="text-[10px] font-mono px-1.5 py-0.5 rounded bg-white/5 text-slate-400 shrink-0">
                            Stock {{ p.stock }}
                          </span>
                        }
                      </div>
                      <p class="text-xs sm:text-[13px] font-bold text-white leading-snug line-clamp-2">
                        {{ p.nombre }}
                      </p>
                    </div>

                    <div class="flex items-center justify-between gap-2 pt-1">
                      <span class="text-sm font-black text-polleria-gold font-mono">
                        {{ p.precio | currencyPEN }}
                      </span>

                      @if (qty > 0) {
                        <div class="flex items-center gap-1" (click)="$event.stopPropagation()">
                          <button type="button" (click)="quitar(p)" aria-label="Quitar uno"
                            class="w-7 h-7 rounded-lg bg-white/10 hover:bg-rose-500/40 text-white text-sm font-bold flex items-center justify-center cursor-pointer transition">
                            −
                          </button>
                          <span class="text-xs font-black font-mono text-emerald-300 w-5 text-center">{{ qty }}</span>
                          <button type="button" (click)="agregar(p)" aria-label="Agregar uno"
                            class="w-7 h-7 rounded-lg bg-emerald-600 hover:bg-emerald-500 text-white text-sm font-bold flex items-center justify-center cursor-pointer transition">
                            +
                          </button>
                        </div>
                      } @else {
                        <span class="w-7 h-7 rounded-lg bg-white/5 group-hover:bg-emerald-600/80 text-slate-300 group-hover:text-white text-sm font-bold flex items-center justify-center transition">
                          +
                        </span>
                      }
                    </div>
                  </div>
                }
              </div>
            }
          </div>

          <!-- Right: Order + Checkout Dock -->
          <div class="w-full lg:w-[400px] shrink-0 min-h-0 flex flex-col p-4 sm:p-5 bg-black/25 gap-3">

            <!-- Cart Header -->
            <div class="flex items-center justify-between shrink-0">
              <h3 class="text-xs font-bold text-slate-300 uppercase tracking-wider">
                Pedido ({{ totalUnidades() }})
              </h3>
              @if (lineas().length > 0) {
                <button type="button" (click)="vaciar()"
                  class="text-[11px] font-bold text-rose-300 hover:text-rose-200 px-2 py-1 rounded-lg bg-rose-500/10 hover:bg-rose-500/20 cursor-pointer transition">
                  Vaciar
                </button>
              }
            </div>

            <!-- Scrollable Cart Items + Notes + Fiscal Data -->
            <div class="flex-1 min-h-0 overflow-y-auto pr-1 space-y-3">
              @if (lineas().length === 0) {
                <div class="min-h-[96px] flex flex-col items-center justify-center text-center border border-dashed border-white/10 rounded-xl p-4">
                  <p class="text-slate-400 text-xs font-medium">Toca cualquier producto de la carta para agregarlo al pedido.</p>
                </div>
              } @else {
                <div class="space-y-2">
                  @for (l of lineas(); track l.producto.id) {
                    <div class="flex items-center justify-between gap-2 p-2.5 rounded-xl bg-black/40 border border-white/10">
                      <div class="flex-1 min-w-0">
                        <p class="text-xs font-bold text-white leading-snug line-clamp-2">{{ l.producto.nombre }}</p>
                        <p class="text-[11px] font-mono text-slate-400">
                          {{ l.producto.precio | currencyPEN }} c/u
                        </p>
                      </div>
                      <div class="flex items-center gap-1 shrink-0">
                        <button type="button" (click)="quitar(l.producto)" aria-label="Disminuir cantidad"
                          class="w-7 h-7 rounded-lg bg-white/10 hover:bg-rose-500/35 text-white text-sm font-bold flex items-center justify-center cursor-pointer transition">−</button>
                        <span class="text-xs font-mono font-bold text-white w-5 text-center">{{ l.cantidad }}</span>
                        <button type="button" (click)="agregar(l.producto)" aria-label="Aumentar cantidad"
                          class="w-7 h-7 rounded-lg bg-white/10 hover:bg-emerald-500/35 text-white text-sm font-bold flex items-center justify-center cursor-pointer transition">+</button>
                      </div>
                      <span class="text-xs font-mono font-bold text-polleria-gold w-16 text-right shrink-0">
                        {{ (l.producto.precio * l.cantidad) | currencyPEN }}
                      </span>
                    </div>
                  }
                </div>
              }
                
              <!-- Receipt type: Consumidor final, Boleta con DNI, Factura (RUC) -->
              <app-cajero-datos-fiscales [(datos)]="datosFiscales" [total]="total()" />
            </div>

            <!-- Fixed Checkout Dock -->
            <div class="border-t border-white/10 pt-3 space-y-3 shrink-0">
              <div class="flex justify-between items-baseline">
                <span class="text-xs font-bold uppercase tracking-wider text-slate-400">Total a cobrar</span>
                <span class="text-2xl font-black text-polleria-gold font-mono">{{ total() | currencyPEN }}</span>
              </div>

              <!-- Payment method -->
              <div class="grid grid-cols-2 gap-1.5">
                <button type="button"
                  data-testid="mostrador-metodo-efectivo"
                  (click)="metodo.set('EFECTIVO')"
                  [disabled]="!cajaAbierta()"
                  [attr.title]="cajaAbierta() ? null : 'Abre la caja para cobrar en efectivo'"
                  [class]="metodo() === 'EFECTIVO'
                    ? 'py-2 rounded-xl text-xs font-bold bg-emerald-600 text-white cursor-pointer disabled:opacity-40 disabled:cursor-not-allowed transition'
                    : 'py-2 rounded-xl text-xs font-bold bg-white/5 text-slate-400 hover:bg-white/10 cursor-pointer border border-white/10 disabled:opacity-40 disabled:cursor-not-allowed transition'">
                  Efectivo
                </button>
                <button type="button"
                  data-testid="mostrador-metodo-mercadopago"
                  (click)="metodo.set('MERCADO_PAGO')"
                  [class]="metodo() === 'MERCADO_PAGO'
                    ? 'py-2 rounded-xl text-xs font-bold bg-cyan-600 text-white cursor-pointer transition'
                    : 'py-2 rounded-xl text-xs font-bold bg-white/5 text-slate-400 hover:bg-white/10 cursor-pointer border border-white/10 transition'">
                  Mercado Pago
                </button>
              </div>

              <!-- Efectivo input -->
              @if (metodo() === 'EFECTIVO') {
                <div class="space-y-2 p-3 rounded-xl bg-black/40 border border-white/10">
                  <div class="flex items-center justify-between gap-2">
                    <label class="text-[11px] text-slate-300 font-bold">Efectivo recibido</label>
                    @if (total() > 0) {
                      @if ((efectivoRecibidoInput || 0) >= total()) {
                        <span class="text-xs font-mono font-bold text-emerald-300">
                          Vuelto: S/ {{ vueltoCalculado() | number:'1.2-2' }}
                        </span>
                      } @else {
                        <span class="text-xs font-mono font-bold text-amber-300">
                          Falta: S/ {{ faltanteCalculado() | number:'1.2-2' }}
                        </span>
                      }
                    }
                  </div>
                  <div class="relative">
                    <span class="absolute left-3 top-1/2 -translate-y-1/2 text-xs font-bold text-polleria-gold font-mono">S/</span>
                    <input type="number" min="0" step="0.10" [(ngModel)]="efectivoRecibidoInput"
                      class="w-full pl-8 pr-3 py-2 rounded-lg bg-black/60 border border-white/10 text-white font-mono text-base font-bold focus:outline-none focus:border-emerald-400" />
                  </div>
                  <div class="grid grid-cols-5 gap-1">
                    <button type="button" (click)="efectivoExacto()"
                      class="py-1.5 rounded-lg bg-white/10 hover:bg-white/20 text-white text-[11px] font-bold cursor-pointer transition">
                      Exacto
                    </button>
                    @for (billete of [20, 50, 100, 200]; track billete) {
                      <button type="button" (click)="seleccionarBillete(billete)"
                        class="py-1.5 rounded-lg bg-white/5 hover:bg-emerald-500/20 text-slate-200 text-[11px] font-mono font-bold cursor-pointer transition border border-white/5">
                        S/{{ billete }}
                      </button>
                    }
                  </div>
                  @if (!cajaAbierta()) {
                    <p class="text-[11px] font-bold text-amber-300">Abre la caja para cobrar en efectivo o utiliza Mercado Pago.</p>
                  }
                </div>
              }

              <!-- Mercado Pago helper -->
              @if (metodo() === 'MERCADO_PAGO') {
                <p class="text-[11px] text-cyan-300/90 bg-cyan-500/10 border border-cyan-500/20 rounded-xl p-2.5 leading-snug">
                  El cliente completará el pago en Mercado Pago Checkout Pro. Al aprobarse, el pedido pasará automáticamente a cocina.
                </p>
              }

              <!-- Actions -->
              <div class="flex gap-2">
                <button type="button" (click)="cerrar.emit()" [disabled]="procesando()"
                  class="px-4 py-2.5 rounded-xl bg-white/5 hover:bg-white/10 text-slate-300 text-xs font-bold cursor-pointer transition border border-white/10 disabled:opacity-40">
                  Cancelar
                </button>
                <button type="button" (click)="confirmar()" [disabled]="!esValido() || procesando()"
                  class="flex-1 py-2.5 px-4 rounded-xl font-bold text-xs uppercase tracking-wider transition cursor-pointer disabled:opacity-40 disabled:cursor-not-allowed shadow-lg"
                  [ngClass]="esValido() ? 'bg-emerald-600 hover:bg-emerald-500 text-white shadow-emerald-950/50' : 'bg-white/5 text-slate-400'">
                  @if (procesando()) {
                    Procesando…
                  } @else if (metodo() === 'MERCADO_PAGO') {
                    Ir a Mercado Pago
                  } @else {
                    Cobrar {{ total() | currencyPEN }}
                  }
                </button>
              </div>
            </div>

          </div>
        </div>
      </div>
    </div>
  `
})
export class CajeroMostradorModalComponent implements OnInit {
  readonly cajaAbierta = input<boolean>(false);
  readonly cajeroNombre = input<string>('Cajero de Turno');
  readonly cerrar = output<void>();
  readonly confirmado = output<TicketComprobanteVista | null>();

  private readonly http = inject(HttpClient);
  private readonly ordersApi = inject(OrdersApiService);
  private readonly paymentService = inject(PaymentService);
  private readonly financeService = inject(FinanceService);
  private readonly notify = inject(NotificationService);
  private readonly platformId = inject(PLATFORM_ID);

  readonly productos = signal<ProductoSimple[]>([]);
  readonly cargandoProductos = signal(true);
  readonly busqueda = signal('');
  readonly categoriaActiva = signal<string>('TODOS');
  readonly lineas = signal<LineaMostrador[]>([]);
  readonly metodo = signal<MetodoPagoMostrador>('MERCADO_PAGO');
  readonly datosFiscales = signal<DatosFiscales>(consumidorFinal());
  efectivoRecibidoInput = 0;
  nombreClienteInput = '';
  observacionesInput = '';
  readonly procesando = signal(false);

  readonly total = computed(() =>
    this.lineas().reduce((s, l) => s + l.producto.precio * l.cantidad, 0)
  );

  readonly totalUnidades = computed(() =>
    this.lineas().reduce((s, l) => s + l.cantidad, 0)
  );

  readonly categorias = computed<CategoriaTab[]>(() => {
    const mapa = new Map<string, CategoriaTab>();
    for (const p of this.productos()) {
      const key = claveCategoria(p.categoria);
      const existente = mapa.get(key);
      if (existente) {
        existente.count += 1;
      } else {
        mapa.set(key, { key, label: etiquetaCategoria(p.categoria), count: 1 });
      }
    }
    return Array.from(mapa.values()).sort(
      (a, b) => (CATEGORIA_ORDEN[a.key] ?? 99) - (CATEGORIA_ORDEN[b.key] ?? 99)
    );
  });

  readonly productosFiltrados = computed(() => {
    const q = normalizarTexto(this.busqueda());
    const cat = this.categoriaActiva();
    return this.productos().filter(p => {
      if (cat !== 'TODOS' && claveCategoria(p.categoria) !== cat) {
        return false;
      }
      if (!q) return true;
      return (
        normalizarTexto(p.nombre).includes(q) ||
        normalizarTexto(etiquetaCategoria(p.categoria)).includes(q)
      );
    });
  });

  ngOnInit(): void {
    this.metodo.set(this.cajaAbierta() ? 'EFECTIVO' : 'MERCADO_PAGO');
    this.http.get<any[]>(`${environment.ordersApiUrl}/productos?soloDisponibles=true`).subscribe({
      next: (ps) => {
        this.productos.set((ps || []).filter(p => p.disponible !== false).map(p => ({
          id: Number(p.id),
          nombre: String(p.nombre),
          precio: Number(p.precio),
          disponible: Boolean(p.disponible),
          categoria: p.categoria,
          stock: p.stock ?? null
        })));
        this.cargandoProductos.set(false);
      },
      error: () => this.cargandoProductos.set(false)
    });
  }

  etiquetaDe(p: ProductoSimple): string {
    return etiquetaCategoria(p.categoria);
  }

  limpiarFiltros(): void {
    this.busqueda.set('');
    this.categoriaActiva.set('TODOS');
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

  vaciar(): void {
    this.lineas.set([]);
    this.efectivoRecibidoInput = 0;
  }

  cantidadDe(p: ProductoSimple): number {
    return this.lineas().find(l => l.producto.id === p.id)?.cantidad ?? 0;
  }

  efectivoExacto(): void {
    this.efectivoRecibidoInput = this.total();
  }

  seleccionarBillete(monto: number): void {
    this.efectivoRecibidoInput = monto;
  }

  sumarEfectivo(extra: number): void {
    this.efectivoRecibidoInput = (this.efectivoRecibidoInput || 0) + extra;
  }

  vueltoCalculado(): number {
    return Math.max(0, Math.round(((Number(this.efectivoRecibidoInput) || 0) - this.total()) * 100) / 100);
  }

  faltanteCalculado(): number {
    return Math.max(0, Math.round((this.total() - (Number(this.efectivoRecibidoInput) || 0)) * 100) / 100);
  }

  esValido(): boolean {
    if (this.lineas().length === 0) return false;
    if (motivoDatosFiscalesInvalidos(this.datosFiscales(), this.total())) return false;
    if (this.metodo() === 'EFECTIVO') {
      return this.cajaAbierta() && (Number(this.efectivoRecibidoInput) || 0) >= this.total();
    }
    return true;
  }

  onBackdrop(event: MouseEvent): void {
    if (event.target === event.currentTarget && !this.procesando()) {
      this.cerrar.emit();
    }
  }

  onEscape(): void {
    if (!this.procesando()) {
      this.cerrar.emit();
    }
  }

  confirmar(): void {
    if (!this.esValido() || this.procesando()) return;
    this.procesando.set(true);

    const fiscal = this.datosFiscales();
    const esFiscalEspecifico = fiscal.tipo === 'FACTURA' || fiscal.tipoDoc === 'DNI';
    const nombreFiscal = fiscal.nombre?.trim() || '';
    const nombreCliente = this.nombreClienteInput.trim() || (esFiscalEspecifico && nombreFiscal ? nombreFiscal : 'Mostrador');
    const datosComprobante: DatosFiscales = esFiscalEspecifico
      ? {
          tipo: fiscal.tipo,
          tipoDoc: fiscal.tipoDoc,
          numDoc: fiscal.numDoc?.trim(),
          nombre: nombreFiscal || nombreCliente,
          ...(fiscal.direccion?.trim() ? { direccion: fiscal.direccion.trim() } : {})
        }
      : { tipo: 'BOLETA', nombre: nombreCliente };

    const observaciones = this.observacionesInput.trim();
    const body = {
      tipo: 'RECOJO',
      canalOrigen: 'SALON',
      estadoInicial: 'PENDIENTE_PAGO',
      nombreCliente,
      ...(observaciones ? { observaciones } : {}),
      items: this.lineas().map(l => ({ productoId: l.producto.id, cantidad: l.cantidad }))
    };

    if (this.metodo() === 'MERCADO_PAGO') {
      this.procesarMercadoPagoDiferido(body, datosComprobante);
      return;
    }

    this.ordersApi.crear(body).subscribe({
      next: (dto) => {
        this.procesarEfectivo(dto, nombreCliente, datosComprobante);
      },
      error: (err) => {
        this.procesando.set(false);
        this.notify.showError('No se pudo crear el pedido', mensajeError(err, 'Intenta nuevamente.'));
      }
    });
  }

  private procesarEfectivo(dto: BackendOrdenResponse, nombreCliente: string, datosComprobante: DatosFiscales): void {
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
          datosComprobante,
          true
        ).subscribe({
          next: (comprobante) => {
            this.procesando.set(false);
            this.notify.showSuccess('Venta en mostrador registrada', `Pedido #${codigo} enviado a cocina`);
            this.confirmado.emit(
              this.construirTicket(ordenId, codigo, nombreCliente, monto, recibido, vuelto, referencia, comprobante)
            );
          },
          error: (err) => {
            this.procesando.set(false);
            this.notify.showError(
              'No se registró el ingreso en caja',
              `El cobro del pedido #${codigo} sí se registró. Registra el ingreso de S/ ${monto.toFixed(2)} manualmente en caja. ${mensajeError(err, '')}`.trim()
            );
            this.confirmado.emit(
              this.construirTicket(ordenId, codigo, nombreCliente, monto, recibido, vuelto, referencia, null)
            );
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

  private procesarMercadoPagoDiferido(
    crearOrdenBody: Record<string, unknown>,
    datosFiscales: DatosFiscales
  ): void {
    const monto = this.total();
    const sufijo = typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function'
      ? crypto.randomUUID()
      : `${Date.now()}-${Math.random().toString(36).slice(2, 10)}`;
    const referenciaExterna = `MOSTRADOR-${sufijo}`;

    this.paymentService.crearPreferenciaMercadoPagoWeb(
      monto,
      'Venta en Mostrador - El San Pollo',
      referenciaExterna
    ).subscribe({
      next: (pref) => {
        const checkoutUrl = pref?.checkoutUrl || null;
        if (!checkoutUrl) {
          this.procesando.set(false);
          this.notify.showError(
            'Mercado Pago no devolvió el enlace de pago',
            'No se creó ningún pedido ni pago. Intenta nuevamente.'
          );
          return;
        }
        if (isPlatformBrowser(this.platformId)) {
          try {
            window.localStorage?.setItem('sanpollo_mp_pending_draft', JSON.stringify({
              origen: 'CAJERO_MOSTRADOR',
              crearOrdenBody,
              datosFiscales,
              referenciaExterna: pref.referenciaExterna || referenciaExterna,
              total: monto
            }));
            window.localStorage?.removeItem('sanpollo_last_order');
            window.localStorage?.removeItem('sanpollo_current_order');
            window.localStorage?.removeItem('sanpollo_cajero_cobro');
          } catch {
            // Storage unavailable
          }
        }
        this.notify.showSuccess('Redirigiendo a Mercado Pago...');
        this.procesando.set(false);
        this.confirmado.emit(null);
        this.navegarAUrl(checkoutUrl);
      },
      error: (err) => {
        this.procesando.set(false);
        this.notify.showError(
          'No se pudo iniciar el pago con Mercado Pago',
          mensajeError(err, 'No se creó ningún pedido ni pago.')
        );
      }
    });
  }

  private construirTicket(
    ordenId: number,
    codigo: string,
    nombreCliente: string,
    monto: number,
    recibido: number,
    vuelto: number,
    referencia: string,
    comprobante: BackendComprobanteResponse | null
  ): TicketComprobanteVista {
    const items: Order['items'] = this.lineas().map(l => ({
      product: {
        id: String(l.producto.id),
        nombre: l.producto.nombre,
        descripcion: '',
        precio: l.producto.precio,
        categoria: (l.producto.categoria || 'POLLOS_A_LA_BRASA') as any,
        imagenUrl: '',
        agotado: false
      },
      cantidad: l.cantidad,
      subtotal: Math.round(l.producto.precio * l.cantidad * 100) / 100
    }));

    return {
      ordenId,
      codigoOrden: codigo,
      fechaHora: new Date().toISOString(),
      cajero: this.cajeroNombre() || 'Cajero de Turno',
      cliente: nombreCliente,
      tipo: 'RECOJO_EN_TIENDA',
      metodo: 'EFECTIVO',
      total: comprobante?.total ?? monto,
      efectivoRecibido: recibido,
      vuelto,
      referencia,
      items,
      comprobante
    };
  }

  protected navegarAUrl(url: string): void {
    if (isPlatformBrowser(this.platformId)) {
      window.location.href = url;
    }
  }
}
