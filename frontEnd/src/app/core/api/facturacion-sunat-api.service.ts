import { Injectable, inject } from '@angular/core';
import { HttpClient, HttpParams } from '@angular/common/http';
import { Observable } from 'rxjs';
import { environment } from '../../../environments/environment';

/** Estado del comprobante ante SUNAT (alineado a EstadoSunat.java). */
export type EstadoSunat = 'ENVIANDO' | 'ACEPTADO' | 'OBSERVADO' | 'RECHAZADO' | 'ERROR' | 'REGISTRADO';

export interface EnvioSunatResponse {
  ordenId: number;
  comprobanteId: number;
  tipo: 'FACTURA' | 'BOLETA';
  serieNumero: string;
  nombreArchivo: string;
  estado: EstadoSunat;
  codigoRespuesta: string | null;
  descripcion: string | null;
  observaciones: string | null;
  hash: string | null;
  total: number;
  intentos: number;
  enviadoEn: string | null;
  tieneCdr: boolean;
}

/** Datos públicos del emisor (footer y tickets). */
export interface EmisorPublico {
  ruc: string;
  razonSocial: string;
  nombreComercial: string;
  direccion: string;
}

export interface EmisorSunat {
  ruc: string;
  razonSocial: string;
  nombreComercial: string;
  direccion: string;
  ubigeo: string;
  departamento: string;
  provincia: string;
  distrito: string;
}

/** WEB = cargado desde la pantalla de admin; SERVIDOR = .env; NINGUNO = no hay certificado utilizable. */
export type OrigenConfig = 'WEB' | 'SERVIDOR' | 'NINGUNO';

export interface CertificadoInfo {
  origen: OrigenConfig;
  sujeto: string | null;
  emisor: string | null;
  serie: string | null;
  venceEn: string | null;
  diasParaVencer: number | null;
  autofirmado: boolean;
  rucCertificado: string | null;
  cargadoEn: string | null;
  cargadoPor: string | null;
  error: string | null;
}

export interface SolInfo {
  origen: OrigenConfig;
  usuario: string | null;
  claveConfigurada: boolean;
  actualizadoEn: string | null;
  actualizadoPor: string | null;
}

/** Estado de la configuración SUNAT. Nunca incluye el certificado, su contraseña ni la clave SOL. */
export interface ConfiguracionSunat {
  emisor: EmisorSunat;
  emisorOrigen: OrigenConfig;
  emisorActualizadoEn: string | null;
  emisorActualizadoPor: string | null;
  certificado: CertificadoInfo;
  sol: SolInfo;
  cifradoDisponible: boolean;
  entorno: 'BETA' | 'PRODUCCION' | 'OTRO';
  advertencias: string[];
}

export interface AuditoriaConfigSunat {
  accion: 'EMISOR_ACTUALIZADO' | 'CERTIFICADO_CARGADO' | 'CLAVE_SOL_ACTUALIZADA' | 'REAUTENTICACION_FALLIDA' | string;
  detalle: string | null;
  usuario: string;
  fecha: string;
}

/**
 * Capa HTTP pura de facturacion-sunat-service (:8089).
 * El interceptor de autenticación adjunta el JWT; por eso XML, CDR y ticket HTML se solicitan como Blob.
 */
@Injectable({ providedIn: 'root' })
export class FacturacionSunatApiService {
  private readonly http = inject(HttpClient);
  private readonly API_URL = environment.facturacionApiUrl || 'http://localhost:8089';

  enviarASunat(ordenId: number): Observable<EnvioSunatResponse> {
    return this.http.post<EnvioSunatResponse>(`${this.API_URL}/facturacion/orden/${ordenId}/enviar`, {});
  }

  obtenerEstado(ordenId: number): Observable<EnvioSunatResponse> {
    return this.http.get<EnvioSunatResponse>(`${this.API_URL}/facturacion/orden/${ordenId}`);
  }

  listar(estado?: EstadoSunat): Observable<EnvioSunatResponse[]> {
    let params = new HttpParams();
    if (estado) {
      params = params.set('estado', estado);
    }
    return this.http.get<EnvioSunatResponse[]>(`${this.API_URL}/facturacion`, { params });
  }

  descargarXml(ordenId: number): Observable<Blob> {
    return this.http.get(`${this.API_URL}/facturacion/orden/${ordenId}/xml`, { responseType: 'blob' });
  }

  descargarCdr(ordenId: number): Observable<Blob> {
    return this.http.get(`${this.API_URL}/facturacion/orden/${ordenId}/cdr`, { responseType: 'blob' });
  }

  obtenerTicketHtml(ordenId: number): Observable<Blob> {
    return this.http.get(`${this.API_URL}/facturacion/orden/${ordenId}/ticket`, { responseType: 'blob' });
  }

  // --- Configuración SUNAT (solo ADMIN, salvo emisorPublico) -----------------------------------

  emisorPublico(): Observable<EmisorPublico> {
    return this.http.get<EmisorPublico>(`${this.API_URL}/facturacion/emisor/publico`);
  }

  obtenerConfiguracion(): Observable<ConfiguracionSunat> {
    return this.http.get<ConfiguracionSunat>(`${this.API_URL}/facturacion/configuracion`);
  }

  actualizarEmisor(emisor: EmisorSunat, passwordAdmin: string): Observable<ConfiguracionSunat> {
    return this.http.put<ConfiguracionSunat>(`${this.API_URL}/facturacion/configuracion/emisor`, { ...emisor, passwordAdmin });
  }

  subirCertificado(archivo: File, password: string, passwordAdmin: string): Observable<ConfiguracionSunat> {
    const form = new FormData();
    form.append('archivo', archivo, archivo.name);
    form.append('password', password);
    form.append('passwordAdmin', passwordAdmin);
    return this.http.post<ConfiguracionSunat>(`${this.API_URL}/facturacion/configuracion/certificado`, form);
  }

  actualizarCredencialesSol(usuario: string, clave: string, passwordAdmin: string): Observable<ConfiguracionSunat> {
    return this.http.put<ConfiguracionSunat>(`${this.API_URL}/facturacion/configuracion/credenciales-sol`,
      { usuario, clave, passwordAdmin });
  }

  auditoria(): Observable<AuditoriaConfigSunat[]> {
    return this.http.get<AuditoriaConfigSunat[]>(`${this.API_URL}/facturacion/configuracion/auditoria`);
  }
}
