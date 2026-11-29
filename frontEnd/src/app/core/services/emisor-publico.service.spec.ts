import { TestBed } from '@angular/core/testing';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { provideHttpClient, withInterceptors } from '@angular/common/http';
import { EMISOR_POR_DEFECTO, EmisorPublicoService } from './emisor-publico.service';
import { authTokenInterceptor } from '../interceptors/auth-token.interceptor';
import { AuthService } from './auth.service';
import { environment } from '../../../environments/environment';

describe('EmisorPublicoService', () => {
  let service: EmisorPublicoService;
  let http: HttpTestingController;
  let auth: jasmine.SpyObj<AuthService>;
  const url = `${environment.facturacionApiUrl || 'http://localhost:8089'}/facturacion/emisor/publico`;

  beforeEach(() => {
    auth = jasmine.createSpyObj('AuthService', ['getAccessToken', 'hasExpiredJwt', 'forceLogout']);
    auth.getAccessToken.and.returnValue(null);
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(withInterceptors([authTokenInterceptor])),
        provideHttpClientTesting(),
        { provide: AuthService, useValue: auth }
      ]
    });
    service = TestBed.inject(EmisorPublicoService);
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  it('carga el emisor configurado una sola vez', () => {
    expect(service.emisor()).toEqual(EMISOR_POR_DEFECTO);
    service.cargar();
    service.cargar();
    http.expectOne(url).flush({ ruc: '20100070970', razonSocial: 'NUEVA S.A.C.', nombreComercial: 'NUEVA', direccion: 'AV 1' });
    expect(service.emisor().ruc).toBe('20100070970');
  });

  it('si el servicio falla con 403 se queda con el valor por defecto y NO cierra la sesión', () => {
    service.cargar();
    http.expectOne(url).flush({}, { status: 403, statusText: 'Forbidden' });
    expect(service.emisor()).toEqual(EMISOR_POR_DEFECTO);
    expect(auth.forceLogout).not.toHaveBeenCalled();
  });

  it('no envía el token aunque haya sesión (endpoint público)', () => {
    auth.getAccessToken.and.returnValue('token-de-sesion');
    auth.hasExpiredJwt.and.returnValue(false);
    service.cargar();
    const req = http.expectOne(url);
    expect(req.request.headers.has('Authorization')).toBeFalse();
    req.flush(EMISOR_POR_DEFECTO);
  });
});
