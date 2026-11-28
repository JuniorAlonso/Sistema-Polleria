package com.sistema.polleria.facturacion.service;

import com.sistema.polleria.facturacion.config.CifradorSecretos;
import com.sistema.polleria.facturacion.config.SunatConfig;
import com.sistema.polleria.facturacion.dto.ConfiguracionSunatDtos.ConfiguracionResponse;
import com.sistema.polleria.facturacion.dto.ConfiguracionSunatDtos.CredencialesSolRequest;
import com.sistema.polleria.facturacion.dto.ConfiguracionSunatDtos.EmisorRequest;
import com.sistema.polleria.facturacion.entity.AuditoriaConfigSunat;
import com.sistema.polleria.facturacion.entity.ConfiguracionSunat;
import com.sistema.polleria.facturacion.repository.AuditoriaConfigSunatRepository;
import com.sistema.polleria.facturacion.repository.ConfiguracionSunatRepository;
import com.sistema.polleria.facturacion.sunat.Certificado;
import com.sistema.polleria.facturacion.sunat.ClienteSunat;
import com.sistema.polleria.facturacion.sunat.Emisor;
import com.sistema.polleria.facturacion.sunat.FirmadorXml;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class ConfiguracionSunatServiceTest {

    private static final String ADMIN = "admin@sanpollo.pe";
    private static final String PASS_ADMIN = "ClaveAdmin123!";

    private final AtomicReference<ConfiguracionSunat> fila = new AtomicReference<>();
    private final List<AuditoriaConfigSunat> eventos = new ArrayList<>();
    private ConfiguracionSunatService service;
    private CifradorSecretos cifrador;
    private FirmadorXml firmadorEntorno;
    private final List<String> verificaciones = new ArrayList<>();

    @BeforeEach
    void setUp() throws Exception {
        ConfiguracionSunatRepository repo = mock(ConfiguracionSunatRepository.class);
        when(repo.findById(ConfiguracionSunat.ID_UNICO)).thenAnswer(inv -> Optional.ofNullable(fila.get()));
        when(repo.save(any(ConfiguracionSunat.class))).thenAnswer(inv -> {
            ConfiguracionSunat c = inv.getArgument(0);
            c.setVersion(c.getVersion() == null ? 0L : c.getVersion() + 1); // simula @Version
            fila.set(c);
            return c;
        });
        AuditoriaConfigSunatRepository auditoria = mock(AuditoriaConfigSunatRepository.class);
        when(auditoria.save(any(AuditoriaConfigSunat.class))).thenAnswer(inv -> {
            eventos.add(inv.getArgument(0));
            return inv.getArgument(0);
        });

        VerificadorAdmin verificador = new VerificadorAdmin("http://localhost:1", "clave-interna", auditoria) {
            @Override
            protected boolean consultar(String email, String password) {
                verificaciones.add(email);
                return PASS_ADMIN.equals(password);
            }
        };

        cifrador = new CifradorSecretos("clave-maestra-de-pruebas-con-32-caracteres!!");
        firmadorEntorno = new FirmadorXml(cargar("/certificado-prueba.p12"), FirmadorXml.Algoritmo.SHA1);
        Emisor emisorEnv = new Emisor("20000000001", "EMPRESA ENV S.A.C.", "ENV", "AV. ENV 1", "110101", "ICA", "ICA", "ICA");

        service = new ConfiguracionSunatService(repo, auditoria, cifrador, verificador, emisorEnv,
                () -> firmadorEntorno,
                new SunatConfig.CredencialesSolEntorno("https://e-beta.sunat.gob.pe/ol-ti-itcpfegem-beta/billService",
                        "MODDATOS", "moddatos"),
                "SHA1");
    }

    @Test
    void sinConfiguracionWebUsaTodoDelEnv() throws Exception {
        assertEquals("20000000001", service.emisor().ruc());
        assertSame(firmadorEntorno, service.firmador());
        assertEquals("20000000001MODDATOS", usuarioDe(service.clienteSunat()));

        ConfiguracionResponse r = service.estado();
        assertEquals("SERVIDOR", r.emisorOrigen());
        assertEquals("SERVIDOR", r.certificado().origen());
        assertEquals("SERVIDOR", r.sol().origen());
        assertEquals("BETA", r.entorno());
        assertTrue(r.cifradoDisponible());
    }

    @Test
    void actualizaEmisorConContrasenaYElRucNuevoSeUsaEnElSiguienteEnvio() throws Exception {
        ConfiguracionResponse r = service.actualizarEmisor(emisor("20100070970"), ADMIN);

        assertEquals("WEB", r.emisorOrigen());
        assertEquals("20100070970", service.emisor().ruc());
        assertEquals("20100070970MODDATOS", usuarioDe(service.clienteSunat()), "el usuario SOL usa el RUC vigente");
        assertEquals(List.of(ADMIN), verificaciones);
        assertEquals(AuditoriaConfigSunat.EMISOR_ACTUALIZADO, eventos.get(0).getAccion());
        assertTrue(eventos.get(0).getDetalle().contains("20000000001 a 20100070970"));
    }

    @Test
    void rechazaRucInvalidoUbigeoMaloYContrasenaIncorrecta() {
        assertThrows(IllegalArgumentException.class, () -> service.actualizarEmisor(emisor("20608945123"), ADMIN));
        EmisorRequest ubigeoMalo = new EmisorRequest("20000000001", "X S.A.C.", null, "AV 1", "11", "ICA", "ICA", "ICA", PASS_ADMIN);
        assertThrows(IllegalArgumentException.class, () -> service.actualizarEmisor(ubigeoMalo, ADMIN));

        EmisorRequest malaClave = new EmisorRequest("20000000001", "X S.A.C.", null, "AV 1", "110101", "ICA", "ICA", "ICA", "mala");
        ReautenticacionFallidaException ex = assertThrows(ReautenticacionFallidaException.class,
                () -> service.actualizarEmisor(malaClave, ADMIN));
        assertEquals(403, ex.getStatus());
        assertNull(fila.get(), "no se guardó nada");
        assertEquals(AuditoriaConfigSunat.REAUTENTICACION_FALLIDA, eventos.get(0).getAccion());
    }

    @Test
    void bloqueaTrasCincoContrasenasIncorrectas() {
        EmisorRequest malaClave = new EmisorRequest("20000000001", "X S.A.C.", null, "AV 1", "110101", "ICA", "ICA", "ICA", "mala");
        for (int i = 0; i < VerificadorAdmin.MAX_FALLOS; i++) {
            assertThrows(ReautenticacionFallidaException.class, () -> service.actualizarEmisor(malaClave, ADMIN));
        }
        ReautenticacionFallidaException ex = assertThrows(ReautenticacionFallidaException.class,
                () -> service.actualizarEmisor(emisor("20000000001"), ADMIN));
        assertEquals(429, ex.getStatus(), "ni con la contraseña correcta mientras dure el bloqueo");
    }

    @Test
    void cargaCertificadoCifradoYLoUsaParaFirmar() throws Exception {
        byte[] p12 = bytes("/certificado-ruc-20000000001.p12");

        ConfiguracionResponse r = service.cargarCertificado(p12, "prueba123", PASS_ADMIN, ADMIN);

        assertEquals("WEB", r.certificado().origen());
        assertEquals("20000000001", r.certificado().rucCertificado());
        assertTrue(r.certificado().autofirmado());
        ConfiguracionSunat guardado = fila.get();
        assertFalse(new String(guardado.getCertPasswordCifrado(), StandardCharsets.ISO_8859_1).contains("prueba123"));
        assertNotSame(firmadorEntorno, service.firmador());
        assertTrue(ConfiguracionSunatService.nombre(service.firmador().certificado().certificado().getSubjectX500Principal())
                .contains("RUC20000000001"));
        assertTrue(r.certificado().sujeto().contains("SERIALNUMBER=RUC20000000001"), "sujeto legible, no en hexadecimal");
        assertSame(service.firmador(), service.firmador(), "se reutiliza mientras no cambie la configuración");
        assertEquals(AuditoriaConfigSunat.CERTIFICADO_CARGADO, eventos.get(0).getAccion());
        assertFalse(eventos.get(0).getDetalle().contains("prueba123"));
    }

    @Test
    void rechazaCertificadoDeOtroRucOContrasenaIncorrectaSinPedirLaDelAdmin() throws Exception {
        IllegalArgumentException otroRuc = assertThrows(IllegalArgumentException.class, () ->
                service.cargarCertificado(bytes("/certificado-ruc-20100070970.p12"), "prueba123", PASS_ADMIN, ADMIN));
        assertTrue(otroRuc.getMessage().contains("20100070970"));

        assertThrows(IllegalArgumentException.class, () ->
                service.cargarCertificado(bytes("/certificado-ruc-20000000001.p12"), "incorrecta", PASS_ADMIN, ADMIN));
        assertThrows(IllegalArgumentException.class, () ->
                service.cargarCertificado(new byte[ConfiguracionSunatService.MAX_CERT_BYTES + 1], "x", PASS_ADMIN, ADMIN));
        assertThrows(IllegalArgumentException.class, () ->
                service.cargarCertificado("no soy un p12".getBytes(StandardCharsets.UTF_8), "x", PASS_ADMIN, ADMIN));
        assertTrue(verificaciones.isEmpty(), "se valida el archivo antes de molestar a auth-service");
        assertNull(fila.get());
    }

    @Test
    void guardaClaveSolCifradaQuitaElRucDelUsuarioYNuncaLaDevuelve() throws Exception {
        ConfiguracionResponse r = service.actualizarCredencialesSol(
                new CredencialesSolRequest("20000000001usuario1", "MiClaveSol!", PASS_ADMIN), ADMIN);

        assertEquals("WEB", r.sol().origen());
        assertEquals("USUARIO1", r.sol().usuario());
        assertTrue(r.sol().claveConfigurada());
        assertFalse(r.toString().contains("MiClaveSol!"), "la respuesta no trae la clave");
        assertFalse(new String(fila.get().getSolClaveCifrada(), StandardCharsets.ISO_8859_1).contains("MiClaveSol!"));
        assertEquals("20000000001USUARIO1", usuarioDe(service.clienteSunat()));
        assertEquals("MiClaveSol!", claveDe(service.clienteSunat()));
        assertFalse(eventos.get(0).getDetalle().contains("MiClaveSol!"));
    }

    @Test
    void sinClaveMaestraNoAceptaSecretosPeroSiDatosDelEmisor() throws Exception {
        Field f = ConfiguracionSunatService.class.getDeclaredField("cifrador");
        f.setAccessible(true);
        f.set(service, new CifradorSecretos(""));

        assertThrows(ConfiguracionNoDisponibleException.class, () -> service.actualizarCredencialesSol(
                new CredencialesSolRequest("MODDATOS", "moddatos", PASS_ADMIN), ADMIN));
        assertThrows(ConfiguracionNoDisponibleException.class, () -> service.cargarCertificado(
                bytes("/certificado-ruc-20000000001.p12"), "prueba123", PASS_ADMIN, ADMIN));
        assertEquals("WEB", service.actualizarEmisor(emisor("20000000001"), ADMIN).emisorOrigen());
        assertFalse(service.estado().cifradoDisponible());
    }

    @Test
    void detectaRucsDentroDelSujetoDelCertificado() {
        assertEquals(java.util.Set.of("20000000001"),
                ConfiguracionSunatService.rucsEn("CN=X, SERIALNUMBER=RUC20000000001, C=PE"));
        assertTrue(ConfiguracionSunatService.rucsEn("CN=PRUEBA UNITARIA, C=PE").isEmpty());
        assertTrue(ConfiguracionSunatService.rucsEn("OID=99920608945123999").isEmpty());
    }

    private static EmisorRequest emisor(String ruc) {
        return new EmisorRequest(ruc, "POLLERIA SAN POLLO DE ICA S.A.C.", "SAN POLLO", "AV. SAN MARTIN 456",
                "110101", "ICA", "ICA", "ICA", PASS_ADMIN);
    }

    private Certificado cargar(String recurso) throws Exception {
        try (InputStream in = getClass().getResourceAsStream(recurso)) {
            return Certificado.desde(in, "prueba123");
        }
    }

    private byte[] bytes(String recurso) throws Exception {
        try (InputStream in = getClass().getResourceAsStream(recurso)) {
            return in.readAllBytes();
        }
    }

    private static String usuarioDe(ClienteSunat c) throws Exception {
        return (String) campo(c, "usuario");
    }

    private static String claveDe(ClienteSunat c) throws Exception {
        return (String) campo(c, "clave");
    }

    private static Object campo(Object o, String nombre) throws Exception {
        Field f = o.getClass().getDeclaredField(nombre);
        f.setAccessible(true);
        return f.get(o);
    }
}
