import { Component, OnInit, computed, inject, signal } from '@angular/core';
import { CommonModule } from '@angular/common';
import { FormsModule } from '@angular/forms';
import {
  AuditoriaConfigSunat,
  ConfiguracionSunat,
  EmisorSunat,
  FacturacionSunatApiService,
  OrigenConfig
} from '../../../../core/api/facturacion-sunat-api.service';
import { EmisorPublicoService } from '../../../../core/services/emisor-publico.service';
import { NotificationService } from '../../../../core/services/notification.service';
import { mensajeError } from '../../../../core/utils/api-error';
import { Observable } from 'rxjs';

type AccionPendiente = 'EMISOR' | 'CERTIFICADO' | 'SOL';

const EMISOR_VACIO: EmisorSunat = {
  ruc: '', razonSocial: '', nombreComercial: '', direccion: '',
  ubigeo: '', departamento: '', provincia: '', distrito: ''
};

/**
 * Configuración SUNAT desde la web (solo ADMIN): datos del emisor, certificado digital y credenciales SOL.
 * Los secretos solo se pueden reemplazar: el backend nunca los devuelve. Cada cambio pide de nuevo
 * la contraseña del administrador.
 */
@Component({
  selector: 'app-sunat-configuracion-panel',
  standalone: true,
  imports: [CommonModule, FormsModule],
  template: `
    <div class="space-y-6">
      <!-- Cabecera -->
      <div class="flex flex-wrap items-center justify-between gap-3">
        <div>
          <h3 class="font-bold text-sm text-white uppercase tracking-wider">Configuración SUNAT</h3>
          <p class="text-xs text-slate-400">RUC del emisor, certificado digital y clave SOL. Los cambios aplican al siguiente envío.</p>
        </div>
        <div class="flex items-center gap-2">
          <button type="button" (click)="cargar()" [disabled]="cargando()"
                  class="px-3 py-1.5 rounded-lg bg-white/5 hover:bg-white/10 text-xs font-bold text-slate-200 transition cursor-pointer disabled:opacity-50">
            {{ cargando() ? 'Cargando...' : 'Recargar' }}
          </button>
        </div>
      </div>

      @if (error()) {
        <div class="p-3 rounded-xl bg-rose-500/10 border border-rose-500/30 text-xs text-rose-200" data-testid="error-carga">{{ error() }}</div>
      }

      @if (config(); as c) {
        @if (c.advertencias.length > 0) {
          <div class="p-3 rounded-xl bg-amber-500/10 border border-amber-500/30 space-y-1" data-testid="advertencias">
            @for (a of c.advertencias; track a) {
              <p class="text-xs text-amber-200">⚠ {{ a }}</p>
            }
          </div>
        }

        <div class="grid grid-cols-1 xl:grid-cols-2 gap-6">
          <!-- 1. Emisor -->
          <section class="bg-[#14161a] rounded-2xl border border-white/10 p-5 space-y-4 xl:col-span-2">
            <div class="flex flex-wrap items-center justify-between gap-2">
              <h4 class="font-bold text-sm text-white">1. Datos del emisor</h4>
              <span class="text-[10px] font-bold px-2 py-0.5 rounded-full" [ngClass]="claseOrigen(c.emisorOrigen)">{{ etiquetaOrigen(c.emisorOrigen) }}</span>
            </div>
            <div class="grid grid-cols-1 md:grid-cols-4 gap-3 text-xs">
              <label class="space-y-1 md:col-span-1">
                <span class="text-slate-400 font-bold">RUC</span>
                <input name="ruc" [(ngModel)]="formEmisor.ruc" (ngModelChange)="rucEditado.set($event)" data-testid="ruc" maxlength="11" inputmode="numeric" class="campo font-mono" />
              </label>
              <label class="space-y-1 md:col-span-3">
                <span class="text-slate-400 font-bold">Razón social</span>
                <input name="razonSocial" [(ngModel)]="formEmisor.razonSocial" maxlength="200" class="campo" />
              </label>
              <label class="space-y-1 md:col-span-2">
                <span class="text-slate-400 font-bold">Nombre comercial</span>
                <input name="nombreComercial" [(ngModel)]="formEmisor.nombreComercial" maxlength="200" class="campo" />
              </label>
              <label class="space-y-1 md:col-span-2">
                <span class="text-slate-400 font-bold">Dirección fiscal</span>
                <input name="direccion" [(ngModel)]="formEmisor.direccion" maxlength="250" class="campo" />
              </label>
              <label class="space-y-1">
                <span class="text-slate-400 font-bold">Ubigeo (INEI)</span>
                <input name="ubigeo" [(ngModel)]="formEmisor.ubigeo" maxlength="6" inputmode="numeric" class="campo font-mono" />
              </label>
              <label class="space-y-1">
                <span class="text-slate-400 font-bold">Departamento</span>
                <input name="departamento" [(ngModel)]="formEmisor.departamento" maxlength="60" class="campo" />
              </label>
              <label class="space-y-1">
                <span class="text-slate-400 font-bold">Provincia</span>
                <input name="provincia" [(ngModel)]="formEmisor.provincia" maxlength="60" class="campo" />
              </label>
              <label class="space-y-1">
                <span class="text-slate-400 font-bold">Distrito</span>
                <input name="distrito" [(ngModel)]="formEmisor.distrito" maxlength="60" class="campo" />
              </label>
            </div>
            @if (errorRuc()) {
              <p class="text-xs text-rose-300" data-testid="error-ruc">{{ errorRuc() }}</p>
            }
            <div class="flex flex-wrap items-center justify-between gap-2">
              <p class="text-[11px] text-slate-500">
                @if (c.emisorActualizadoEn) { Último cambio: {{ c.emisorActualizadoEn | date:'dd/MM/yyyy HH:mm' }} por {{ c.emisorActualizadoPor }} }
                @else { Tomado del archivo .env del servidor. }
                Los comprobantes ya enviados conservan su RUC.
              </p>
              <button type="button" (click)="pedirConfirmacion('EMISOR')" [disabled]="!!errorRuc() || guardando()"
                      data-testid="guardar-emisor" class="boton-primario">Guardar datos del emisor</button>
            </div>
          </section>

          <!-- 2. Certificado -->
          <section class="bg-[#14161a] rounded-2xl border border-white/10 p-5 space-y-4">
            <div class="flex items-center justify-between gap-2">
              <h4 class="font-bold text-sm text-white">2. Certificado digital</h4>
              <span class="text-[10px] font-bold px-2 py-0.5 rounded-full" [ngClass]="claseOrigen(c.certificado.origen)">{{ etiquetaOrigen(c.certificado.origen) }}</span>
            </div>
            @if (c.certificado.sujeto) {
              <dl class="text-xs space-y-1 text-slate-300" data-testid="info-certificado">
                <div><dt class="inline text-slate-500">A nombre de: </dt><dd class="inline break-all">{{ c.certificado.sujeto }}</dd></div>
                <div><dt class="inline text-slate-500">RUC en el certificado: </dt><dd class="inline font-mono">{{ c.certificado.rucCertificado || 'no indica' }}</dd></div>
                <div>
                  <dt class="inline text-slate-500">Vence: </dt>
                  <dd class="inline" [ngClass]="(c.certificado.diasParaVencer ?? 999) <= 30 ? 'text-amber-300 font-bold' : ''">
                    {{ c.certificado.venceEn | date:'dd/MM/yyyy' }}
                    @if (c.certificado.diasParaVencer !== null) { ({{ c.certificado.diasParaVencer }} días) }
                  </dd>
                </div>
                @if (c.certificado.autofirmado) {
                  <div class="text-amber-300">Autofirmado: solo sirve para el entorno de pruebas (beta).</div>
                }
                @if (c.certificado.cargadoEn) {
                  <div class="text-slate-500">Subido el {{ c.certificado.cargadoEn | date:'dd/MM/yyyy HH:mm' }} por {{ c.certificado.cargadoPor }}</div>
                }
              </dl>
            } @else {
              <p class="text-xs text-rose-300">No hay certificado utilizable{{ c.certificado.error ? ': ' + c.certificado.error : '.' }}</p>
            }
            <div class="space-y-2 text-xs border-t border-white/5 pt-3">
              <label class="block space-y-1">
                <span class="text-slate-400 font-bold">Nuevo certificado (.p12 o .pfx, máx. 50 KB)</span>
                <input type="file" accept=".p12,.pfx,application/x-pkcs12" (change)="elegirArchivo($event)"
                       data-testid="archivo-certificado" class="block w-full text-slate-300 text-xs file:mr-3 file:px-3 file:py-1.5 file:rounded-lg file:border-0 file:bg-white/10 file:text-white" />
              </label>
              <label class="block space-y-1">
                <span class="text-slate-400 font-bold">Contraseña del certificado</span>
                <!-- readonly hasta el foco: el navegador no autocompleta campos readonly -->
                <input type="password" name="certPassword" [(ngModel)]="certPassword" autocomplete="new-password"
                       [readonly]="!editables.has('certPassword')" (focus)="habilitar('certPassword')"
                       data-testid="cert-password" class="campo" />
              </label>
              <button type="button" (click)="pedirConfirmacion('CERTIFICADO')"
                      [disabled]="!archivo() || !c.cifradoDisponible || guardando()"
                      data-testid="subir-certificado" class="boton-primario w-full">Subir certificado</button>
            </div>
          </section>

          <!-- 3. SOL -->
          <section class="bg-[#14161a] rounded-2xl border border-white/10 p-5 space-y-4">
            <div class="flex items-center justify-between gap-2">
              <h4 class="font-bold text-sm text-white">3. Usuario y clave SOL</h4>
              <span class="text-[10px] font-bold px-2 py-0.5 rounded-full" [ngClass]="claseOrigen(c.sol.origen)">{{ etiquetaOrigen(c.sol.origen) }}</span>
            </div>
            <dl class="text-xs space-y-1 text-slate-300">
              <div><dt class="inline text-slate-500">Usuario actual: </dt><dd class="inline font-mono" data-testid="usuario-sol">{{ c.emisor.ruc }}{{ c.sol.usuario }}</dd></div>
              <div><dt class="inline text-slate-500">Clave: </dt><dd class="inline">{{ c.sol.claveConfigurada ? 'configurada ✔' : 'sin configurar' }}</dd></div>
              @if (c.sol.actualizadoEn) {
                <div class="text-slate-500">Cambiada el {{ c.sol.actualizadoEn | date:'dd/MM/yyyy HH:mm' }} por {{ c.sol.actualizadoPor }}</div>
              }
            </dl>
            <div class="space-y-2 text-xs border-t border-white/5 pt-3">
              <label class="block space-y-1">
                <span class="text-slate-400 font-bold">Usuario secundario (sin el RUC)</span>
                <!-- readonly hasta el foco: así Chrome no mete aquí el correo del login (ignora autocomplete="off") -->
                <input name="solUsuario" [(ngModel)]="solUsuario" maxlength="41" autocomplete="off" placeholder="MODDATOS"
                       [readonly]="!editables.has('solUsuario')" (focus)="habilitar('solUsuario')"
                       data-testid="sol-usuario" class="campo font-mono uppercase" />
                @if (errorSolUsuario()) {
                  <p class="text-red-400" data-testid="error-sol-usuario">{{ errorSolUsuario() }}</p>
                }
              </label>
              <label class="block space-y-1">
                <span class="text-slate-400 font-bold">Clave SOL</span>
                <input type="password" name="solClave" [(ngModel)]="solClave" maxlength="100" autocomplete="new-password"
                       [readonly]="!editables.has('solClave')" (focus)="habilitar('solClave')"
                       data-testid="sol-clave" class="campo" />
              </label>
              <button type="button" (click)="pedirConfirmacion('SOL')"
                      [disabled]="!solUsuario.trim() || !!errorSolUsuario() || !solClave || !c.cifradoDisponible || guardando()"
                      data-testid="guardar-sol" class="boton-primario w-full">Guardar credenciales SOL</button>
            </div>
          </section>

          <!-- 4. Auditoría -->
          <section class="bg-[#14161a] rounded-2xl border border-white/10 p-5 space-y-3 xl:col-span-2">
            <h4 class="font-bold text-sm text-white">Historial de cambios</h4>
            @if (auditoria().length === 0) {
              <p class="text-xs text-slate-500">Todavía no hay cambios registrados.</p>
            } @else {
              <div class="overflow-x-auto">
                <table class="w-full text-xs text-left">
                  <thead class="text-slate-500 uppercase text-[10px]">
                    <tr><th class="py-1 pr-3">Fecha</th><th class="py-1 pr-3">Acción</th><th class="py-1 pr-3">Usuario</th><th class="py-1">Detalle</th></tr>
                  </thead>
                  <tbody class="text-slate-300">
                    @for (a of auditoria(); track $index) {
                      <tr class="border-t border-white/5">
                        <td class="py-1.5 pr-3 whitespace-nowrap">{{ a.fecha | date:'dd/MM/yyyy HH:mm' }}</td>
                        <td class="py-1.5 pr-3 whitespace-nowrap" [ngClass]="a.accion === 'REAUTENTICACION_FALLIDA' ? 'text-rose-300' : ''">{{ etiquetaAccion(a.accion) }}</td>
                        <td class="py-1.5 pr-3">{{ a.usuario }}</td>
                        <td class="py-1.5 break-all">{{ a.detalle }}</td>
                      </tr>
                    }
                  </tbody>
                </table>
              </div>
            }
          </section>
        </div>
      }
    </div>

    <!-- Confirmación con contraseña del admin -->
    @if (accionPendiente()) {
      <div class="fixed inset-0 z-50 bg-black/70 flex items-center justify-center p-4" (click)="cancelarConfirmacion()">
        <div class="w-full max-w-sm bg-[#14161a] border border-white/10 rounded-2xl p-5 space-y-4" (click)="$event.stopPropagation()"
             role="dialog" aria-modal="true" aria-labelledby="titulo-confirmar-sunat">
          <h4 id="titulo-confirmar-sunat" class="font-bold text-sm text-white">Confirma con tu contraseña</h4>
          <p class="text-xs text-slate-400">{{ descripcionAccion() }}</p>
          <input type="password" [(ngModel)]="passwordAdmin" name="passwordAdmin" autocomplete="current-password"
                 placeholder="Contraseña de administrador" (keyup.enter)="confirmar()" data-testid="password-admin" class="campo" />
          @if (errorConfirmacion()) {
            <p class="text-xs text-rose-300" data-testid="error-confirmacion">{{ errorConfirmacion() }}</p>
          }
          <div class="flex justify-end gap-2">
            <button type="button" (click)="cancelarConfirmacion()" class="px-3 py-1.5 rounded-lg bg-white/5 text-xs text-slate-200 cursor-pointer">Cancelar</button>
            <button type="button" (click)="confirmar()" [disabled]="!passwordAdmin || guardando()" data-testid="confirmar" class="boton-primario">
              {{ guardando() ? 'Guardando...' : 'Confirmar' }}
            </button>
          </div>
        </div>
      </div>
    }
  `,
  styles: [`
    .campo { width: 100%; padding: 0.5rem 0.75rem; border-radius: 0.75rem; background: rgba(0,0,0,0.4);
             border: 1px solid rgba(255,255,255,0.1); color: #fff; font-size: 0.75rem; outline: none; }
    .campo:focus { border-color: #f5b301; }
    .boton-primario { padding: 0.5rem 1rem; border-radius: 0.75rem; background: #f5b301; color: #0f172a; font-size: 0.75rem;
                      font-weight: 700; text-transform: uppercase; letter-spacing: 0.05em; cursor: pointer; }
    .boton-primario:disabled { opacity: 0.4; cursor: not-allowed; }
  `]
})
export class SunatConfiguracionPanelComponent implements OnInit {
  private readonly api = inject(FacturacionSunatApiService);
  private readonly emisorPublico = inject(EmisorPublicoService);
  private readonly notify = inject(NotificationService);

  readonly config = signal<ConfiguracionSunat | null>(null);
  readonly auditoria = signal<AuditoriaConfigSunat[]>([]);
  readonly cargando = signal(false);
  readonly guardando = signal(false);
  readonly error = signal<string | null>(null);
  readonly accionPendiente = signal<AccionPendiente | null>(null);
  readonly errorConfirmacion = signal<string | null>(null);
  readonly archivo = signal<File | null>(null);
  /** Copia de trabajo para validar el RUC al vuelo (los inputs con ngModel no son señales). */
  protected readonly rucEditado = signal('');

  formEmisor: EmisorSunat = { ...EMISOR_VACIO };
  certPassword = '';
  solUsuario = '';
  solClave = '';
  passwordAdmin = '';

  readonly errorRuc = computed(() => validarRuc(this.rucEditado()));

  /** Campos sensibles que ya recibieron foco (antes están readonly para que el navegador no los autocomplete). */
  readonly editables = new Set<string>();

  habilitar(campo: string): void {
    this.editables.add(campo);
  }

  /** Mismo criterio que el backend: solo letras y números (puede venir con el RUC delante). */
  errorSolUsuario(): string | null {
    const usuario = this.solUsuario.trim();
    if (!usuario) return null;
    return /^[A-Za-z0-9]{1,41}$/.test(usuario)
      ? null
      : 'El usuario SOL solo lleva letras y números (ej. MODDATOS), no un correo.';
  }

  readonly descripcionAccion = computed(() => {
    switch (this.accionPendiente()) {
      case 'EMISOR': return `Vas a guardar el emisor con RUC ${this.formEmisor.ruc}. Los próximos comprobantes saldrán con este RUC.`;
      case 'CERTIFICADO': return `Vas a reemplazar el certificado digital por "${this.archivo()?.name ?? ''}".`;
      case 'SOL': return 'Vas a reemplazar el usuario y la clave SOL con los que se envía a SUNAT.';
      default: return '';
    }
  });

  ngOnInit(): void {
    this.cargar();
  }

  cargar(): void {
    this.cargando.set(true);
    this.error.set(null);
    this.api.obtenerConfiguracion().subscribe({
      next: (c) => {
        this.aplicar(c);
        this.cargando.set(false);
      },
      error: (err) => {
        this.cargando.set(false);
        this.error.set(mensajeError(err, 'No se pudo cargar la configuración SUNAT. ¿Está levantado facturacion-sunat-service?'));
      }
    });
    this.api.auditoria().subscribe({ next: (a) => this.auditoria.set(a), error: () => this.auditoria.set([]) });
  }

  elegirArchivo(event: Event): void {
    const input = event.target as HTMLInputElement;
    const archivo = input.files?.[0] ?? null;
    if (archivo && archivo.size > 50 * 1024) {
      this.notify.showError('Archivo demasiado grande', 'Un certificado .p12/.pfx pesa pocos KB (máximo 50 KB).');
      input.value = '';
      this.archivo.set(null);
      return;
    }
    this.archivo.set(archivo);
  }

  pedirConfirmacion(accion: AccionPendiente): void {
    this.rucEditado.set(this.formEmisor.ruc);
    if (accion === 'EMISOR' && validarRuc(this.formEmisor.ruc)) {
      return;
    }
    this.passwordAdmin = '';
    this.errorConfirmacion.set(null);
    this.accionPendiente.set(accion);
  }

  cancelarConfirmacion(): void {
    if (this.guardando()) return;
    this.accionPendiente.set(null);
    this.passwordAdmin = '';
    this.errorConfirmacion.set(null);
  }

  confirmar(): void {
    const accion = this.accionPendiente();
    if (!accion || !this.passwordAdmin || this.guardando()) return;
    const password = this.passwordAdmin;
    let peticion: Observable<ConfiguracionSunat>;
    if (accion === 'EMISOR') {
      peticion = this.api.actualizarEmisor({ ...this.formEmisor, ruc: this.formEmisor.ruc.trim() }, password);
    } else if (accion === 'CERTIFICADO') {
      const archivo = this.archivo();
      if (!archivo) return;
      peticion = this.api.subirCertificado(archivo, this.certPassword, password);
    } else {
      peticion = this.api.actualizarCredencialesSol(this.solUsuario.trim(), this.solClave, password);
    }

    this.guardando.set(true);
    this.errorConfirmacion.set(null);
    peticion.subscribe({
      next: (c) => {
        this.guardando.set(false);
        this.accionPendiente.set(null);
        this.passwordAdmin = '';
        if (accion === 'CERTIFICADO') {
          this.certPassword = '';
          this.archivo.set(null);
        }
        if (accion === 'SOL') {
          this.solClave = '';
          this.solUsuario = '';
        }
        this.aplicar(c);
        this.notify.showSuccess('Configuración SUNAT guardada', this.mensajeExito(accion));
        this.api.auditoria().subscribe({ next: (a) => this.auditoria.set(a), error: () => {} });
      },
      error: (err) => {
        this.guardando.set(false);
        this.passwordAdmin = '';
        const msg = mensajeError(err, 'No se pudo guardar la configuración SUNAT.');
        // 403/429: contraseña incorrecta o bloqueo → se queda el diálogo abierto para reintentar.
        if (err?.status === 403 || err?.status === 429) {
          this.errorConfirmacion.set(msg);
          return;
        }
        this.accionPendiente.set(null);
        this.notify.showError('No se guardó', msg);
      }
    });
  }

  protected etiquetaOrigen(origen: OrigenConfig): string {
    return origen === 'WEB' ? 'Cargado desde la web' : origen === 'SERVIDOR' ? 'Del servidor (.env)' : 'Sin configurar';
  }

  protected claseOrigen(origen: OrigenConfig): string {
    return origen === 'WEB' ? 'bg-emerald-500/20 text-emerald-300'
      : origen === 'SERVIDOR' ? 'bg-slate-700/60 text-slate-300' : 'bg-rose-500/20 text-rose-300';
  }

  protected etiquetaAccion(accion: string): string {
    switch (accion) {
      case 'EMISOR_ACTUALIZADO': return 'Emisor';
      case 'CERTIFICADO_CARGADO': return 'Certificado';
      case 'CLAVE_SOL_ACTUALIZADA': return 'Clave SOL';
      case 'REAUTENTICACION_FALLIDA': return 'Contraseña incorrecta';
      default: return accion;
    }
  }

  private aplicar(c: ConfiguracionSunat): void {
    this.config.set(c);
    this.formEmisor = { ...c.emisor };
    this.rucEditado.set(c.emisor.ruc);
    this.emisorPublico.actualizarLocal({
      ruc: c.emisor.ruc, razonSocial: c.emisor.razonSocial,
      nombreComercial: c.emisor.nombreComercial, direccion: c.emisor.direccion
    });
  }

  private mensajeExito(accion: AccionPendiente): string {
    if (accion === 'EMISOR') return 'Los próximos comprobantes usarán los nuevos datos del emisor.';
    if (accion === 'CERTIFICADO') return 'El certificado quedó guardado cifrado y se usará en la próxima firma.';
    return 'Las credenciales SOL quedaron guardadas cifradas.';
  }
}

const PESOS_RUC = [5, 4, 3, 2, 7, 6, 5, 4, 3, 2];

/** Misma validación que el backend (SunatConfig.rucValido). Devuelve el error o null. */
export function validarRuc(ruc: string | null | undefined): string | null {
  const r = (ruc ?? '').trim();
  if (!/^(10|15|16|17|20)\d{9}$/.test(r)) {
    return 'El RUC debe tener 11 dígitos y empezar en 10, 15, 16, 17 o 20.';
  }
  const suma = PESOS_RUC.reduce((s, p, i) => s + p * Number(r[i]), 0);
  let digito = 11 - (suma % 11);
  if (digito === 10) digito = 0;
  if (digito === 11) digito = 1;
  return digito === Number(r[10]) ? null : 'El dígito verificador del RUC no es correcto. Para pruebas usa 20000000001.';
}
