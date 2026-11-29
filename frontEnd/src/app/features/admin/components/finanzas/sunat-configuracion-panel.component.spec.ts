import { ComponentFixture, TestBed } from '@angular/core/testing';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { provideHttpClient } from '@angular/common/http';
import { SunatConfiguracionPanelComponent, validarRuc } from './sunat-configuracion-panel.component';
import { NotificationService } from '../../../../core/services/notification.service';
import { EmisorPublicoService } from '../../../../core/services/emisor-publico.service';
import { ConfiguracionSunat } from '../../../../core/api/facturacion-sunat-api.service';
import { environment } from '../../../../../environments/environment';

describe('SunatConfiguracionPanelComponent', () => {
  let fixture: ComponentFixture<SunatConfiguracionPanelComponent>;
  let component: SunatConfiguracionPanelComponent;
  let http: HttpTestingController;
  let notify: jasmine.SpyObj<NotificationService>;
  const base = `${environment.facturacionApiUrl || 'http://localhost:8089'}/facturacion/configuracion`;

  const config = (over: Partial<ConfiguracionSunat> = {}): ConfiguracionSunat => ({
    emisor: {
      ruc: '20000000001', razonSocial: 'POLLERIA SAN POLLO DE ICA S.A.C.', nombreComercial: 'SAN POLLO',
      direccion: 'AV. SAN MARTIN 456', ubigeo: '110101', departamento: 'ICA', provincia: 'ICA', distrito: 'ICA'
    },
    emisorOrigen: 'SERVIDOR',
    emisorActualizadoEn: null,
    emisorActualizadoPor: null,
    certificado: {
      origen: 'SERVIDOR', sujeto: 'CN=PRUEBA', emisor: 'CN=PRUEBA', serie: 'AB', venceEn: '2036-01-01T00:00:00',
      diasParaVencer: 3000, autofirmado: true, rucCertificado: null, cargadoEn: null, cargadoPor: null, error: null
    },
    sol: { origen: 'SERVIDOR', usuario: 'MODDATOS', claveConfigurada: true, actualizadoEn: null, actualizadoPor: null },
    cifradoDisponible: true,
    entorno: 'BETA',
    advertencias: [],
    ...over
  });

  function iniciar(c: ConfiguracionSunat = config()): void {
    fixture.detectChanges();
    http.expectOne(base).flush(c);
    http.expectOne(`${base}/auditoria`).flush([]);
    fixture.detectChanges();
  }

  const el = (id: string): HTMLElement | null => fixture.nativeElement.querySelector(`[data-testid="${id}"]`);

  beforeEach(async () => {
    notify = jasmine.createSpyObj('NotificationService', ['showSuccess', 'showWarning', 'showError', 'showInfo']);
    await TestBed.configureTestingModule({
      imports: [SunatConfiguracionPanelComponent],
      providers: [provideHttpClient(), provideHttpClientTesting(), { provide: NotificationService, useValue: notify }]
    }).compileComponents();
    fixture = TestBed.createComponent(SunatConfiguracionPanelComponent);
    component = fixture.componentInstance;
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  it('valida el RUC igual que el backend (dígito verificador)', () => {
    expect(validarRuc('20000000001')).toBeNull();
    expect(validarRuc('20100070970')).toBeNull();
    expect(validarRuc('20608945123')).toContain('dígito verificador');
    expect(validarRuc('123')).toContain('11 dígitos');
  });

  it('muestra el usuario SOL completo y el estado de la clave sin pedir nunca secretos al backend', () => {
    iniciar();
    expect(el('usuario-sol')?.textContent?.trim()).toBe('20000000001MODDATOS');
    expect(fixture.nativeElement.textContent).toContain('configurada ✔');
  });

  it('bloquea guardar un RUC inválido y no abre la confirmación', () => {
    iniciar();
    const input = el('ruc') as HTMLInputElement;
    input.value = '20608945123';
    input.dispatchEvent(new Event('input'));
    fixture.detectChanges();

    expect(el('error-ruc')?.textContent).toContain('dígito verificador');
    expect((el('guardar-emisor') as HTMLButtonElement).disabled).toBeTrue();
  });

  it('guarda el emisor con la contraseña del admin y actualiza el RUC público', () => {
    iniciar();
    component.formEmisor.ruc = '20100070970';
    component.pedirConfirmacion('EMISOR');
    component.passwordAdmin = 'Admin123!';
    component.confirmar();

    const req = http.expectOne(`${base}/emisor`);
    expect(req.request.method).toBe('PUT');
    expect(req.request.body.ruc).toBe('20100070970');
    expect(req.request.body.passwordAdmin).toBe('Admin123!');
    req.flush(config({ emisor: { ...config().emisor, ruc: '20100070970' }, emisorOrigen: 'WEB' }));
    http.expectOne(`${base}/auditoria`).flush([]);

    expect(component.passwordAdmin).toBe('');
    expect(component.accionPendiente()).toBeNull();
    expect(TestBed.inject(EmisorPublicoService).emisor().ruc).toBe('20100070970');
    expect(notify.showSuccess).toHaveBeenCalled();
  });

  it('con contraseña incorrecta (403) mantiene el diálogo abierto y muestra el error', () => {
    iniciar();
    component.solUsuario = 'MODDATOS';
    component.solClave = 'moddatos';
    component.pedirConfirmacion('SOL');
    component.passwordAdmin = 'mala';
    component.confirmar();

    http.expectOne(`${base}/credenciales-sol`).flush(
      { error: 'La contraseña de administrador no es correcta.' }, { status: 403, statusText: 'Forbidden' });
    fixture.detectChanges();

    expect(component.accionPendiente()).toBe('SOL');
    expect(el('error-confirmacion')?.textContent).toContain('no es correcta');
    expect(component.passwordAdmin).toBe('');
    expect(component.solClave).toBe('moddatos', 'no se borra lo que escribió para reintentar');
  });

  it('sube el certificado como multipart y limpia archivo y contraseñas al terminar', () => {
    iniciar();
    const archivo = new File([new Uint8Array([1, 2, 3])], 'empresa.p12', { type: 'application/x-pkcs12' });
    component.archivo.set(archivo);
    component.certPassword = 'clavecert';
    component.pedirConfirmacion('CERTIFICADO');
    component.passwordAdmin = 'Admin123!';
    component.confirmar();

    const req = http.expectOne(`${base}/certificado`);
    const form = req.request.body as FormData;
    expect(form.get('password')).toBe('clavecert');
    expect(form.get('passwordAdmin')).toBe('Admin123!');
    expect((form.get('archivo') as File).name).toBe('empresa.p12');
    req.flush(config({ certificado: { ...config().certificado, origen: 'WEB' } }));
    http.expectOne(`${base}/auditoria`).flush([]);

    expect(component.archivo()).toBeNull();
    expect(component.certPassword).toBe('');
  });

  it('no deja que el navegador autocomplete el usuario SOL y rechaza un correo', () => {
    iniciar();
    const usuario = el('sol-usuario') as HTMLInputElement;
    expect(usuario.readOnly).toBeTrue();
    expect((el('sol-clave') as HTMLInputElement).readOnly).toBeTrue();
    expect((el('cert-password') as HTMLInputElement).readOnly).toBeTrue();

    usuario.dispatchEvent(new Event('focus'));
    fixture.detectChanges();
    expect(usuario.readOnly).toBeFalse();

    component.solUsuario = 'admin.polleria@yopmail.com';
    component.solClave = 'x';
    fixture.detectChanges();
    expect(el('error-sol-usuario')?.textContent).toContain('no un correo');
    expect((el('guardar-sol') as HTMLButtonElement).disabled).toBeTrue();

    component.solUsuario = '20000000001MODDATOS';
    fixture.detectChanges();
    expect(el('error-sol-usuario')).toBeNull();
    expect((el('guardar-sol') as HTMLButtonElement).disabled).toBeFalse();
  });

  it('sin clave de cifrado en el servidor deshabilita certificado y SOL y lo advierte', () => {
    iniciar(config({ cifradoDisponible: false, advertencias: ['El servidor no tiene SUNAT_CLAVE_CIFRADO'] }));
    component.solUsuario = 'X';
    component.solClave = 'Y';
    fixture.detectChanges();

    expect(el('advertencias')?.textContent).toContain('SUNAT_CLAVE_CIFRADO');
    expect((el('guardar-sol') as HTMLButtonElement).disabled).toBeTrue();
    expect((el('subir-certificado') as HTMLButtonElement).disabled).toBeTrue();
  });
});
