import { Injectable, PLATFORM_ID, inject, signal } from '@angular/core';
import { isPlatformBrowser } from '@angular/common';
import { EmisorPublico, FacturacionSunatApiService } from '../api/facturacion-sunat-api.service';

/** Valores que se muestran mientras carga o si facturacion-sunat-service no responde. */
export const EMISOR_POR_DEFECTO: EmisorPublico = {
  ruc: '20000000001',
  razonSocial: 'POLLERIA SAN POLLO DE ICA S.A.C.',
  nombreComercial: 'POLLERIA SAN POLLO DE ICA',
  direccion: 'AV. SAN MARTIN 456'
};

/**
 * RUC, razón social y dirección del emisor tal como están configurados en SUNAT (pantalla de admin o .env).
 * Lo usan el footer y el ticket del cajero, así nunca quedan desalineados con lo que se envía a SUNAT.
 */
@Injectable({ providedIn: 'root' })
export class EmisorPublicoService {
  private readonly api = inject(FacturacionSunatApiService);
  private readonly platformId = inject(PLATFORM_ID);
  private cargado = false;

  readonly emisor = signal<EmisorPublico>(EMISOR_POR_DEFECTO);

  /** Carga una sola vez por sesión del navegador; `forzar` vuelve a pedirlo (tras editarlo en admin). */
  cargar(forzar = false): void {
    if (!isPlatformBrowser(this.platformId) || (this.cargado && !forzar)) {
      return;
    }
    this.cargado = true;
    this.api.emisorPublico().subscribe({
      next: (e) => {
        if (e?.ruc) {
          this.emisor.set(e);
        }
      },
      // Silencioso: el footer sigue con los valores por defecto.
      error: () => { this.cargado = false; }
    });
  }

  actualizarLocal(e: EmisorPublico): void {
    this.emisor.set(e);
    this.cargado = true;
  }
}
