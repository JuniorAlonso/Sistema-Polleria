import { Injectable, inject } from '@angular/core';
import { HttpClient } from '@angular/common/http';
import { Observable } from 'rxjs';
import { BackendMetodoPago, BackendPagoResponse } from '../models/api-contracts.model';
import {
  MercadoPagoPaymentMethod,
  MercadoPagoPreferenceResponse,
  MercadoPagoWebPreferenceResponse,
  PagoOrdenAdmin,
  VerificacionPagoWebResponse
} from '../models/payment.model';
import { environment } from '../../../environments/environment';

/** Capa HTTP pura de payments-service (:8083). Sin estado, sin mapeo a modelos de UI. */
@Injectable({ providedIn: 'root' })
export class PaymentsApiService {
  private readonly http = inject(HttpClient);
  private readonly API_URL = environment.paymentsApiUrl || 'http://localhost:8083';

  listar(filtro?: { estado?: string; fecha?: string; limit?: number }): Observable<BackendPagoResponse[]> {
    const params: Record<string, string | number> = {};
    if (filtro?.estado) params['estado'] = filtro.estado;
    if (filtro?.fecha) params['fecha'] = filtro.fecha;
    if (filtro?.limit && filtro.limit > 0) params['limit'] = filtro.limit;
    return Object.keys(params).length > 0
      ? this.http.get<BackendPagoResponse[]>(`${this.API_URL}/pagos`, { params })
      : this.http.get<BackendPagoResponse[]>(`${this.API_URL}/pagos`);
  }

  /** Cashier inbox: payments filtered by state (ADMIN, CAJERO). */
  listarPorEstado(estado: string): Observable<BackendPagoResponse[]> {
    return this.http.get<BackendPagoResponse[]>(`${this.API_URL}/pagos`, { params: { estado } });
  }

  /** Uploads the payment proof image for an order (CLIENTE owner, ADMIN, CAJERO). */
  subirComprobante(ordenId: number | string, file: File): Observable<BackendPagoResponse> {
    const form = new FormData();
    form.append('file', file);
    return this.http.post<BackendPagoResponse>(`${this.API_URL}/pagos/orden/${ordenId}/comprobante`, form);
  }

  iniciar(body: unknown): Observable<BackendPagoResponse> {
    return this.http.post<BackendPagoResponse>(`${this.API_URL}/pagos`, body);
  }

  obtenerPorOrden(ordenId: number | string): Observable<BackendPagoResponse> {
    return this.http.get<BackendPagoResponse>(`${this.API_URL}/pagos/orden/${ordenId}`);
  }

  obtenerPagoAdminPorOrden(ordenId: number | string): Observable<PagoOrdenAdmin> {
    return this.http.get<PagoOrdenAdmin>(`${this.API_URL}/pagos/orden/${ordenId}`);
  }

  obtener(pagoId: number | string): Observable<BackendPagoResponse> {
    return this.http.get<BackendPagoResponse>(`${this.API_URL}/pagos/${pagoId}`);
  }

  confirmar(
    pagoId: number | string,
    body: { referenciaExterna: string; detalle: string; metodoPago?: BackendMetodoPago }
  ): Observable<BackendPagoResponse> {
    return this.http.patch<BackendPagoResponse>(`${this.API_URL}/pagos/${pagoId}/confirmar`, body);
  }

  verificar(pagoId: number | string, body: unknown): Observable<PagoOrdenAdmin> {
    return this.http.post<PagoOrdenAdmin>(`${this.API_URL}/pagos/${pagoId}/verificar`, body);
  }

  crearPreferenciaMercadoPago(body: unknown): Observable<MercadoPagoPreferenceResponse> {
    return this.http.post<MercadoPagoPreferenceResponse>(`${this.API_URL}/pagos/mercadopago/preferencia`, body);
  }

  crearPreferenciaMercadoPagoWeb(body: {
    monto: number;
    descripcion?: string;
    referenciaExterna?: string;
  }): Observable<MercadoPagoWebPreferenceResponse> {
    return this.http.post<MercadoPagoWebPreferenceResponse>(
      `${this.API_URL}/pagos/mercadopago/preferencia-web`,
      body
    );
  }

  verificarPagoWeb(params: {
    payment_id: string;
    external_reference: string;
    monto?: string;
  }): Observable<VerificacionPagoWebResponse> {
    return this.http.get<VerificacionPagoWebResponse>(`${this.API_URL}/pagos/mercadopago/verificar-web`, { params });
  }

  confirmarPagoWeb(body: {
    ordenId: number;
    paymentId: string;
    referenciaExterna: string;
  }): Observable<BackendPagoResponse> {
    return this.http.post<BackendPagoResponse>(`${this.API_URL}/pagos/mercadopago/confirmar-web`, body);
  }

  listarMediosDePagoMercadoPago(): Observable<MercadoPagoPaymentMethod[]> {
    return this.http.get<MercadoPagoPaymentMethod[]>(`${this.API_URL}/pagos/mercadopago/medios-pago`);
  }

  confirmarRetornoMercadoPago(params: Record<string, string>): Observable<BackendPagoResponse> {
    return this.http.get<BackendPagoResponse>(`${this.API_URL}/pagos/mercadopago/retorno`, { params });
  }

  pagarConYapeOtp(body: unknown): Observable<BackendPagoResponse> {
    return this.http.post<BackendPagoResponse>(`${this.API_URL}/pagos/yape-otp`, body);
  }

  registrarCobroEfectivo(body: unknown): Observable<BackendPagoResponse> {
    return this.http.post<BackendPagoResponse>(`${this.API_URL}/pagos/cobro-efectivo`, body);
  }
}
