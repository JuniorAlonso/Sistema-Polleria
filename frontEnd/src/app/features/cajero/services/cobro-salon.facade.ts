import { Injectable, inject } from '@angular/core';
import { Observable, catchError, map, of, switchMap, throwError } from 'rxjs';
import { PaymentService } from '../../../core/services/payment.service';
import { FinanceService } from '../../../core/services/finance.service';
import { FinanceApiService } from '../../../core/api/finance-api.service';
import { OrdersService } from '../../../core/services/orders.service';
import { Order } from '../../../core/models/order.model';
import { PaymentMethod } from '../../../core/models/order.model';
import { PaymentTransaction } from '../../../core/models/payment.model';
import { BackendComprobanteResponse } from '../../../core/models/api-contracts.model';
import { PaymentAdapter } from '../../../core/adapters/payment.adapter';
import { mensajeError } from '../../../core/utils/api-error';
import { DatosFiscales } from '../models/datos-fiscales';
import { MetodoCobro } from '../models/cajero.models';

/** Step of the charge that failed. */
export type PasoCobro = 'MESA' | 'CAJA' | 'PAGO' | 'COMPROBANTE' | 'CIERRE';

export interface ErrorCobro {
  paso: PasoCobro;
  mensaje: string;
  /** True when the money was already taken: the comanda must stay pending, never be charged again. */
  pagoAprobado: boolean;
  comprobante?: BackendComprobanteResponse;
}

export interface ResultadoCobro {
  comprobante: BackendComprobanteResponse;
}

export interface ResultadoInicioMercadoPago {
  yaAprobado: boolean;
  checkoutUrl: string | null;
  pagoId?: number;
  referenciaExterna?: string;
}

const ESTADOS_CERRADOS = ['COMPLETADO', 'ENTREGADO', 'CANCELADO'];

/**
 * Charge of a dine-in comanda at the POS (plan 03, flow 4.1): payment, then receipt and cash income
 * in one finance transaction, then order and table closing. The pending steps are derived from the
 * backend on every call (D3.17): an APPROVED payment is never charged again, and the receipt is
 * idempotent per order, so retrying after any failure only completes what is missing.
 */
@Injectable({ providedIn: 'root' })
export class CobroSalonFacade {
  private readonly pagos = inject(PaymentService);
  private readonly finanzas = inject(FinanceService);
  private readonly finanzasApi = inject(FinanceApiService);
  private readonly ordenes = inject(OrdersService);

  cobrar(orden: Order, metodo: MetodoCobro, referencia: string, datosFiscales: DatosFiscales): Observable<ResultadoCobro> {
    return this.pagos.obtenerPorOrden(orden.id).pipe(
      switchMap(existente => {
        const aprobado = existente?.estado === 'APROBADO';
        // On a retry the approved payment decides whether cash entered the drawer, never the method
        // currently selected on screen (D3.13, R3.12).
        const esEfectivo = aprobado ? existente?.metodo === 'EFECTIVO_CONTRAENTREGA' : metodo === 'EFECTIVO';
        const mesa$ = aprobado ? of(undefined) : this.verificarMesa(orden);
        return mesa$.pipe(
          switchMap(() => this.verificarCaja(esEfectivo, aprobado)),
          switchMap(() => aprobado ? of(undefined) : this.aprobarPago(existente, orden, metodo, referencia)),
          switchMap(() =>
            this.finanzas.registrarVentaEnCaja(orden.id, datosFiscales, esEfectivo).pipe(
              catchError(err => throwError(() => this.error('COMPROBANTE', err, 'No se pudo emitir el comprobante', true)))
            )
          )
        );
      }),
      switchMap(comprobante => this.cerrarOrden(orden, comprobante))
    );
  }

  /**
   * Starts a Mercado Pago Checkout Pro flow for a dine-in order (same gateway preference as web
   * checkout). If the payment is already APPROVED, skips redirecting so the cashier only completes
   * receipt emission and order closing.
   */
  iniciarMercadoPago(orden: Order): Observable<ResultadoInicioMercadoPago> {
    return this.pagos.obtenerPorOrden(orden.id).pipe(
      switchMap(existente => {
        if (existente?.estado === 'APROBADO') {
          return of({ yaAprobado: true, checkoutUrl: null, pagoId: Number(existente.id) });
        }
        if (existente?.estado === 'CANCELADO') {
          return throwError(() => ({
            paso: 'PAGO',
            mensaje: 'El pago de esta orden fue cancelado; no se puede cobrar.',
            pagoAprobado: false
          } satisfies ErrorCobro));
        }
        return this.verificarMesa(orden).pipe(
          switchMap(() => this.pagos.crearPreferenciaMercadoPagoWeb(
            orden.total,
            `Comanda #${orden.id} - El San Pollo`,
            `SALON-${orden.id}-${Date.now()}`
          )),
          map(pref => ({
            yaAprobado: false,
            checkoutUrl: pref.checkoutUrl || null,
            referenciaExterna: pref.referenciaExterna
          })),
          catchError(err => throwError(() => this.esErrorCobro(err)
            ? err
            : this.error('PAGO', err, 'No se pudo generar el enlace de Mercado Pago', false)))
        );
      })
    );
  }

  /** Fresh read of the table state before taking any money: orders-service only closes a SALON
   * comanda whose table is in POR_COBRAR (plan 01, D1.2), so charging any other one would leave
   * money taken and the comanda open. Without mesaEstado (older backend) the charge goes on.
   */
  private verificarMesa(orden: Order): Observable<void> {
    const bloqueo = (mensaje: string) => throwError(() => ({ paso: 'MESA', mensaje, pagoAprobado: false } satisfies ErrorCobro));
    return this.ordenes.obtenerOrden(orden.id).pipe(
      catchError(() => bloqueo('No se pudo verificar el estado de la mesa. Intenta de nuevo; no se cobró nada.')),
      switchMap(actual => !actual.mesaEstado || actual.mesaEstado === 'POR_COBRAR'
        ? of(undefined)
        : bloqueo(`La mesa todavía no pidió la cuenta (estado ${actual.mesaEstado}). El mozo debe pasarla a POR_COBRAR antes del cobro.`))
    );
  }

  /** Fresh read of the cash register: the cached signal may be stale (R3.7). */
  private verificarCaja(esEfectivo: boolean, pagoAprobado: boolean): Observable<void> {
    if (!esEfectivo) return of(undefined);
    return this.finanzasApi.obtenerCajaActual().pipe(
      catchError(() => of(null)),
      switchMap(caja => caja?.estado === 'ABIERTA'
        ? of(undefined)
        : throwError(() => ({
            paso: 'CAJA',
            mensaje: pagoAprobado
              ? 'El cobro en efectivo ya está aprobado, pero no hay una caja abierta para registrar el ingreso. Abre la caja y vuelve a confirmar.'
              : 'No hay una caja abierta. Abre la caja para cobrar en efectivo; Mercado Pago sigue disponible.',
            pagoAprobado
          } satisfies ErrorCobro)))
    );
  }

  private aprobarPago(existente: PaymentTransaction | null, orden: Order, metodo: MetodoCobro, referencia: string): Observable<void> {
    if (existente?.estado === 'CANCELADO') {
      return throwError(() => ({
        paso: 'PAGO', mensaje: 'El pago de esta orden fue cancelado; no se puede cobrar.', pagoAprobado: false
      } satisfies ErrorCobro));
    }
    const pagoId$ = existente
      ? of(Number(existente.id))
      : this.pagos.iniciarPago(orden.id, orden.total, metodo as unknown as PaymentMethod).pipe(map(tx => Number(tx.id)));
    const backendMetodo = PaymentAdapter.toBackendMetodoPago(metodo as unknown as PaymentMethod);
    return pagoId$.pipe(
      switchMap(pagoId => this.pagos.confirmarPago(pagoId, referencia, backendMetodo)),
      switchMap(confirmado => confirmado?.estado === 'APROBADO'
        ? of(undefined)
        : throwError(() => ({
            paso: 'PAGO', mensaje: 'No se pudo confirmar el cobro en el servicio de pagos.', pagoAprobado: false
          } satisfies ErrorCobro))),
      catchError(err => throwError(() => this.esErrorCobro(err)
        ? err
        : this.error('PAGO', err, 'No se pudo registrar el cobro', false)))
    );
  }

  private cerrarOrden(orden: Order, comprobante: BackendComprobanteResponse): Observable<ResultadoCobro> {
    if (ESTADOS_CERRADOS.includes(orden.estado)) return of({ comprobante });
    return this.ordenes.completarOrdenSalon(orden.id, orden.estado).pipe(
      map(() => ({ comprobante })),
      catchError(err => throwError(() => ({
        ...this.error('CIERRE', err, 'No se pudo cerrar la comanda', true),
        comprobante
      } satisfies ErrorCobro)))
    );
  }

  private error(paso: PasoCobro, err: unknown, porDefecto: string, pagoAprobado: boolean): ErrorCobro {
    return { paso, mensaje: mensajeError(err, porDefecto), pagoAprobado };
  }

  private esErrorCobro(err: unknown): err is ErrorCobro {
    return !!err && typeof err === 'object' && 'paso' in err && 'pagoAprobado' in err;
  }
}
