package com.sistema.polleria.facturacion.service;

import com.sistema.polleria.facturacion.config.CifradorSecretos;
import com.sistema.polleria.facturacion.config.SunatConfig;
import com.sistema.polleria.facturacion.dto.ConfiguracionSunatDtos.AuditoriaDto;
import com.sistema.polleria.facturacion.dto.ConfiguracionSunatDtos.CertificadoInfo;
import com.sistema.polleria.facturacion.dto.ConfiguracionSunatDtos.ConfiguracionResponse;
import com.sistema.polleria.facturacion.dto.ConfiguracionSunatDtos.CredencialesSolRequest;
import com.sistema.polleria.facturacion.dto.ConfiguracionSunatDtos.EmisorDto;
import com.sistema.polleria.facturacion.dto.ConfiguracionSunatDtos.EmisorPublico;
import com.sistema.polleria.facturacion.dto.ConfiguracionSunatDtos.EmisorRequest;
import com.sistema.polleria.facturacion.dto.ConfiguracionSunatDtos.SolInfo;
import com.sistema.polleria.facturacion.entity.AuditoriaConfigSunat;
import com.sistema.polleria.facturacion.entity.ConfiguracionSunat;
import com.sistema.polleria.facturacion.repository.AuditoriaConfigSunatRepository;
import com.sistema.polleria.facturacion.repository.ConfiguracionSunatRepository;
import com.sistema.polleria.facturacion.sunat.Certificado;
import com.sistema.polleria.facturacion.sunat.ClienteSunat;
import com.sistema.polleria.facturacion.sunat.Emisor;
import com.sistema.polleria.facturacion.sunat.FirmadorXml;
import com.sistema.polleria.facturacion.sunat.ProveedorSunat;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.security.cert.X509Certificate;
import javax.security.auth.x500.X500Principal;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Configuración SUNAT editable desde la web (emisor, certificado digital y credenciales SOL).
 *
 * <p>Cada dato se toma de la web si el admin lo cargó; si no, del .env (comportamiento anterior).
 * Implementa {@link ProveedorSunat}: FacturacionService le pide emisor, firmador y cliente SOAP en
 * cada envío, así un cambio hecho en la web aplica al siguiente comprobante sin reiniciar.
 */
@Slf4j
@Service
public class ConfiguracionSunatService implements ProveedorSunat {

    static final int MAX_CERT_BYTES = 50 * 1024;
    static final String CTX_CERT = "configuracion_sunat.cert_cifrado";
    static final String CTX_CERT_PASSWORD = "configuracion_sunat.cert_password_cifrado";
    static final String CTX_SOL = "configuracion_sunat.sol_clave_cifrada";
    static final int DIAS_AVISO_VENCIMIENTO = 30;
    private static final Pattern RUC_EN_TEXTO = Pattern.compile("(?<!\\d)((?:10|15|16|17|20)\\d{9})(?!\\d)");
    private static final Map<String, String> OIDS_LEGIBLES = Map.of(
            "2.5.4.5", "SERIALNUMBER",
            "2.5.4.97", "ORGANIZATIONIDENTIFIER",
            "2.5.4.4", "SURNAME",
            "2.5.4.42", "GIVENNAME",
            "2.5.4.12", "TITLE",
            "1.2.840.113549.1.9.1", "EMAILADDRESS");
    private static final String XML_PRUEBA_FIRMA = "<prueba xmlns:ext=\"urn:oasis:names:specification:ubl:schema:xsd:"
            + "CommonExtensionComponents-2\"><ext:ExtensionContent/></prueba>";

    private final ConfiguracionSunatRepository repositorio;
    private final AuditoriaConfigSunatRepository auditoria;
    private final CifradorSecretos cifrador;
    private final VerificadorAdmin verificador;
    private final Emisor emisorEntorno;
    private final Supplier<FirmadorXml> firmadorEntorno;
    private final SunatConfig.CredencialesSolEntorno solEntorno;
    private final FirmadorXml.Algoritmo algoritmo;

    private record CacheFirmador(Long version, FirmadorXml firmador) {
    }

    private record CacheCliente(String llave, ClienteSunat cliente) {
    }

    private volatile CacheFirmador cacheFirmador;
    private volatile CacheCliente cacheCliente;

    public ConfiguracionSunatService(ConfiguracionSunatRepository repositorio,
                                     AuditoriaConfigSunatRepository auditoria,
                                     CifradorSecretos cifrador,
                                     VerificadorAdmin verificador,
                                     Emisor emisorEntorno,
                                     Supplier<FirmadorXml> firmadorEntorno,
                                     SunatConfig.CredencialesSolEntorno solEntorno,
                                     @Value("${sunat.firma.algoritmo:SHA1}") String algoritmo) {
        this.repositorio = repositorio;
        this.auditoria = auditoria;
        this.cifrador = cifrador;
        this.verificador = verificador;
        this.emisorEntorno = emisorEntorno;
        this.firmadorEntorno = firmadorEntorno;
        this.solEntorno = solEntorno;
        this.algoritmo = FirmadorXml.Algoritmo.valueOf(algoritmo.trim().toUpperCase(Locale.ROOT));
    }

    // =============================================================================================
    // ProveedorSunat: lo que usa FacturacionService en cada envío
    // =============================================================================================

    @Override
    public Emisor emisor() {
        return config().filter(ConfiguracionSunat::tieneEmisor).map(ConfiguracionSunatService::emisorDe)
                .orElse(emisorEntorno);
    }

    @Override
    public FirmadorXml firmador() {
        Optional<ConfiguracionSunat> c = config().filter(ConfiguracionSunat::tieneCertificado);
        if (c.isEmpty()) {
            return firmadorEntorno.get();
        }
        ConfiguracionSunat cfg = c.get();
        CacheFirmador cache = cacheFirmador;
        if (cache != null && Objects.equals(cache.version(), cfg.getVersion())) {
            return cache.firmador();
        }
        FirmadorXml firmador = new FirmadorXml(certificadoGuardado(cfg), algoritmo);
        cacheFirmador = new CacheFirmador(cfg.getVersion(), firmador);
        return firmador;
    }

    @Override
    public ClienteSunat clienteSunat() {
        Optional<ConfiguracionSunat> c = config();
        String ruc = c.filter(ConfiguracionSunat::tieneEmisor).map(ConfiguracionSunat::getRuc).orElse(emisorEntorno.ruc());
        boolean web = c.isPresent() && c.get().tieneCredencialesSol();
        String usuario = SunatConfig.usuarioCompleto(ruc, web ? c.get().getSolUsuario() : solEntorno.usuario());
        String llave = solEntorno.url() + "|" + usuario + "|" + (web ? "web:" + c.get().getVersion() : "env");

        CacheCliente cache = cacheCliente;
        if (cache != null && cache.llave().equals(llave)) {
            return cache.cliente();
        }
        String clave = web
                ? new String(cifrador.descifrar(c.get().getSolClaveCifrada(), CTX_SOL), StandardCharsets.UTF_8)
                : solEntorno.clave();
        ClienteSunat cliente = new ClienteSunat(solEntorno.url(), usuario, clave);
        cacheCliente = new CacheCliente(llave, cliente);
        return cliente;
    }

    // =============================================================================================
    // Lectura para la pantalla de admin
    // =============================================================================================

    public EmisorPublico emisorPublico() {
        Emisor e = emisor();
        return new EmisorPublico(e.ruc(), e.razonSocial(), e.nombreComercial(), e.direccion());
    }

    public ConfiguracionResponse estado() {
        Optional<ConfiguracionSunat> c = config();
        Emisor emisor = emisor();
        boolean emisorWeb = c.map(ConfiguracionSunat::tieneEmisor).orElse(false);
        List<String> advertencias = new ArrayList<>();

        CertificadoInfo cert = infoCertificado(c.orElse(null), emisor, advertencias);
        SolInfo sol = c.filter(ConfiguracionSunat::tieneCredencialesSol)
                .map(x -> new SolInfo("WEB", x.getSolUsuario(), true, x.getSolActualizadoEn(), x.getSolActualizadoPor()))
                .orElseGet(() -> new SolInfo("SERVIDOR", solEntorno.usuario(),
                        solEntorno.clave() != null && !solEntorno.clave().isBlank(), null, null));

        String entorno = entorno();
        if (!cifrador.disponible()) {
            advertencias.add("El servidor no tiene SUNAT_CLAVE_CIFRADO: puedes editar los datos del emisor, pero no"
                    + " subir certificado ni clave SOL desde la web.");
        }
        if ("PRODUCCION".equals(entorno) && "MODDATOS".equalsIgnoreCase(sol.usuario())) {
            advertencias.add("Estás en PRODUCCIÓN con el usuario de pruebas MODDATOS: SUNAT rechazará los envíos.");
        }

        return new ConfiguracionResponse(dto(emisor), emisorWeb ? "WEB" : "SERVIDOR",
                c.map(ConfiguracionSunat::getEmisorActualizadoEn).orElse(null),
                c.map(ConfiguracionSunat::getEmisorActualizadoPor).orElse(null),
                cert, sol, cifrador.disponible(), entorno, advertencias);
    }

    public List<AuditoriaDto> auditoria() {
        return auditoria.findAllByOrderByFechaDesc(PageRequest.of(0, 50)).stream()
                .map(a -> new AuditoriaDto(a.getAccion(), a.getDetalle(), a.getUsuario(), a.getFecha()))
                .toList();
    }

    // =============================================================================================
    // Cambios (todos exigen la contraseña del admin)
    // =============================================================================================

    public ConfiguracionResponse actualizarEmisor(EmisorRequest req, String usuario) {
        if (req == null) {
            throw new IllegalArgumentException("Faltan los datos del emisor");
        }
        String ruc = texto(req.ruc(), "RUC", 11);
        if (!SunatConfig.rucValido(ruc)) {
            throw new IllegalArgumentException("El RUC " + ruc + " no es válido (11 dígitos, empieza en 10/15/16/17/20"
                    + " y con dígito verificador correcto). Para pruebas en BETA usa 20000000001.");
        }
        String razonSocial = texto(req.razonSocial(), "Razón social", 200);
        String nombreComercial = req.nombreComercial() == null || req.nombreComercial().isBlank()
                ? razonSocial : texto(req.nombreComercial(), "Nombre comercial", 200);
        String direccion = texto(req.direccion(), "Dirección fiscal", 250);
        String ubigeo = texto(req.ubigeo(), "Ubigeo", 6);
        if (!ubigeo.matches("\\d{6}")) {
            throw new IllegalArgumentException("El ubigeo debe tener 6 dígitos (código INEI del distrito, p. ej. 110101)");
        }
        String departamento = texto(req.departamento(), "Departamento", 60);
        String provincia = texto(req.provincia(), "Provincia", 60);
        String distrito = texto(req.distrito(), "Distrito", 60);

        verificador.verificar(usuario, req.passwordAdmin());

        ConfiguracionSunat cfg = configOCrear();
        String rucAnterior = emisor().ruc();
        cfg.setRuc(ruc);
        cfg.setRazonSocial(razonSocial);
        cfg.setNombreComercial(nombreComercial);
        cfg.setDireccion(direccion);
        cfg.setUbigeo(ubigeo);
        cfg.setDepartamento(departamento);
        cfg.setProvincia(provincia);
        cfg.setDistrito(distrito);
        cfg.setEmisorActualizadoEn(ahora());
        cfg.setEmisorActualizadoPor(usuario);
        repositorio.save(cfg);

        auditar(AuditoriaConfigSunat.EMISOR_ACTUALIZADO, rucAnterior.equals(ruc)
                ? "Datos del emisor actualizados (RUC " + ruc + ")"
                : "RUC cambiado de " + rucAnterior + " a " + ruc, usuario);
        return estado();
    }

    public ConfiguracionResponse cargarCertificado(byte[] archivo, String password, String passwordAdmin, String usuario) {
        exigirCifrado();
        if (archivo == null || archivo.length == 0) {
            throw new IllegalArgumentException("Selecciona el archivo del certificado (.p12 o .pfx)");
        }
        if (archivo.length > MAX_CERT_BYTES) {
            throw new IllegalArgumentException("El archivo pesa demasiado para ser un certificado (máximo 50 KB)");
        }
        if (password == null) {
            password = "";
        }
        if (password.length() > 200) {
            throw new IllegalArgumentException("La contraseña del certificado es demasiado larga");
        }

        Certificado cert;
        try {
            cert = Certificado.desde(new ByteArrayInputStream(archivo), password);
        } catch (CertificadoSunatException e) {
            throw new IllegalArgumentException(e.getMessage());
        }
        String rucEmisor = emisor().ruc();
        Set<String> rucsCert = rucsEn(nombre(cert.certificado().getSubjectX500Principal()));
        if (!rucsCert.isEmpty() && !rucsCert.contains(rucEmisor)) {
            throw new IllegalArgumentException("El certificado pertenece al RUC " + String.join(", ", rucsCert)
                    + ", pero el emisor configurado es " + rucEmisor
                    + ". Cambia primero el RUC del emisor o sube el certificado de esa empresa.");
        }
        try {
            new FirmadorXml(cert, algoritmo).firmar(XML_PRUEBA_FIRMA);
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("El certificado no sirve para firmar con " + algoritmo + ": " + e.getMessage());
        }

        verificador.verificar(usuario, passwordAdmin);

        X509Certificate x509 = cert.certificado();
        ConfiguracionSunat cfg = configOCrear();
        cfg.setCertCifrado(cifrador.cifrar(archivo, CTX_CERT));
        cfg.setCertPasswordCifrado(cifrador.cifrar(password.getBytes(StandardCharsets.UTF_8), CTX_CERT_PASSWORD));
        cfg.setCertSujeto(recortar(nombre(x509.getSubjectX500Principal()), 500));
        cfg.setCertEmisor(recortar(nombre(x509.getIssuerX500Principal()), 500));
        cfg.setCertSerie(recortar(x509.getSerialNumber().toString(16).toUpperCase(Locale.ROOT), 100));
        cfg.setCertVenceEn(LocalDateTime.ofInstant(x509.getNotAfter().toInstant(), FacturacionService.ZONA_LIMA));
        cfg.setCertCargadoEn(ahora());
        cfg.setCertCargadoPor(usuario);
        repositorio.save(cfg);
        cacheFirmador = null;

        auditar(AuditoriaConfigSunat.CERTIFICADO_CARGADO, recortar("Certificado " + cfg.getCertSujeto()
                + " (vence " + cfg.getCertVenceEn().toLocalDate() + ")", 500), usuario);
        return estado();
    }

    public ConfiguracionResponse actualizarCredencialesSol(CredencialesSolRequest req, String usuario) {
        exigirCifrado();
        if (req == null) {
            throw new IllegalArgumentException("Faltan el usuario y la clave SOL");
        }
        String usuarioSol = texto(req.usuario(), "Usuario SOL", 41).toUpperCase(Locale.ROOT);
        String ruc = emisor().ruc();
        if (usuarioSol.startsWith(ruc)) {
            usuarioSol = usuarioSol.substring(ruc.length());
        }
        if (!usuarioSol.matches("[A-Z0-9]{1,30}")) {
            throw new IllegalArgumentException("El usuario SOL secundario solo admite letras y números (sin el RUC delante),"
                    + " p. ej. MODDATOS");
        }
        if (req.clave() == null || req.clave().isBlank()) {
            throw new IllegalArgumentException("Escribe la clave SOL");
        }
        if (req.clave().length() > 100) {
            throw new IllegalArgumentException("La clave SOL es demasiado larga");
        }

        verificador.verificar(usuario, req.passwordAdmin());

        ConfiguracionSunat cfg = configOCrear();
        cfg.setSolUsuario(usuarioSol);
        cfg.setSolClaveCifrada(cifrador.cifrar(req.clave().getBytes(StandardCharsets.UTF_8), CTX_SOL));
        cfg.setSolActualizadoEn(ahora());
        cfg.setSolActualizadoPor(usuario);
        repositorio.save(cfg);
        cacheCliente = null;

        auditar(AuditoriaConfigSunat.CLAVE_SOL_ACTUALIZADA, "Usuario SOL " + ruc + usuarioSol + " y clave actualizados", usuario);
        return estado();
    }

    // =============================================================================================
    // Apoyo
    // =============================================================================================

    private CertificadoInfo infoCertificado(ConfiguracionSunat cfg, Emisor emisor, List<String> advertencias) {
        String origen;
        X509Certificate x509;
        LocalDateTime cargadoEn = null;
        String cargadoPor = null;
        try {
            if (cfg != null && cfg.tieneCertificado()) {
                origen = "WEB";
                cargadoEn = cfg.getCertCargadoEn();
                cargadoPor = cfg.getCertCargadoPor();
                x509 = firmador().certificado().certificado();
            } else {
                origen = "SERVIDOR";
                x509 = firmadorEntorno.get().certificado().certificado();
            }
        } catch (RuntimeException e) {
            boolean web = cfg != null && cfg.tieneCertificado();
            advertencias.add("No hay un certificado utilizable: " + e.getMessage());
            return new CertificadoInfo(web ? "WEB" : "NINGUNO", web ? cfg.getCertSujeto() : null, null, null,
                    web ? cfg.getCertVenceEn() : null, null, false, null, cargadoEn, cargadoPor, e.getMessage());
        }

        String sujeto = nombre(x509.getSubjectX500Principal());
        String emisorCert = nombre(x509.getIssuerX500Principal());
        LocalDateTime vence = LocalDateTime.ofInstant(x509.getNotAfter().toInstant(), FacturacionService.ZONA_LIMA);
        long dias = Duration.between(ahora(), vence).toDays();
        boolean autofirmado = sujeto.equals(emisorCert);
        Set<String> rucs = rucsEn(sujeto);
        String rucCert = rucs.isEmpty() ? null : String.join(", ", rucs);

        if (dias < 0) {
            advertencias.add("El certificado digital está VENCIDO: SUNAT rechazará las firmas.");
        } else if (dias <= DIAS_AVISO_VENCIMIENTO) {
            advertencias.add("El certificado digital vence en " + dias + " días. Renuévalo y súbelo antes de esa fecha.");
        }
        if (!rucs.isEmpty() && !rucs.contains(emisor.ruc())) {
            advertencias.add("El certificado es del RUC " + rucCert + " pero el emisor es " + emisor.ruc()
                    + ": SUNAT rechazará la firma.");
        }
        if (autofirmado && "PRODUCCION".equals(entorno())) {
            advertencias.add("El certificado es autofirmado (de pruebas): en PRODUCCIÓN necesitas uno emitido por una"
                    + " entidad certificadora.");
        }
        return new CertificadoInfo(origen, sujeto, emisorCert, x509.getSerialNumber().toString(16).toUpperCase(Locale.ROOT),
                vence, dias, autofirmado, rucCert, cargadoEn, cargadoPor, null);
    }

    private Certificado certificadoGuardado(ConfiguracionSunat cfg) {
        byte[] p12 = cifrador.descifrar(cfg.getCertCifrado(), CTX_CERT);
        String password = new String(cifrador.descifrar(cfg.getCertPasswordCifrado(), CTX_CERT_PASSWORD),
                StandardCharsets.UTF_8);
        return Certificado.desde(new ByteArrayInputStream(p12), password);
    }

    String entorno() {
        String url = solEntorno.url() == null ? "" : solEntorno.url().toLowerCase(Locale.ROOT);
        if (url.contains("e-beta.sunat.gob.pe")) {
            return "BETA";
        }
        if (url.contains("e-factura.sunat.gob.pe")) {
            return "PRODUCCION";
        }
        return "OTRO";
    }

    private Optional<ConfiguracionSunat> config() {
        return repositorio.findById(ConfiguracionSunat.ID_UNICO);
    }

    private ConfiguracionSunat configOCrear() {
        return config().orElseGet(() -> ConfiguracionSunat.builder().id(ConfiguracionSunat.ID_UNICO).build());
    }

    private void exigirCifrado() {
        if (!cifrador.disponible()) {
            throw new ConfiguracionNoDisponibleException("Para guardar certificado o clave SOL desde la web, el servidor"
                    + " necesita la variable SUNAT_CLAVE_CIFRADO (mínimo 32 caracteres aleatorios).");
        }
    }

    private void auditar(String accion, String detalle, String usuario) {
        auditoria.save(AuditoriaConfigSunat.builder()
                .accion(accion).detalle(recortar(detalle, 500)).usuario(usuario).fecha(ahora()).build());
        log.info("Configuración SUNAT [{}] por {}: {}", accion, usuario, detalle);
    }

    /**
     * Nombre legible del certificado. Sin el mapa, Java escribe SERIALNUMBER (donde los certificados
     * peruanos suelen poner "RUC2060...") como OID en hexadecimal y el RUC no se podría leer.
     */
    static String nombre(X500Principal principal) {
        return principal.getName(X500Principal.RFC2253, OIDS_LEGIBLES);
    }

    static Set<String> rucsEn(String texto) {
        Set<String> rucs = new LinkedHashSet<>();
        if (texto != null) {
            Matcher m = RUC_EN_TEXTO.matcher(texto);
            while (m.find()) {
                if (SunatConfig.rucValido(m.group(1))) {
                    rucs.add(m.group(1));
                }
            }
        }
        return rucs;
    }

    private static Emisor emisorDe(ConfiguracionSunat c) {
        return new Emisor(c.getRuc(), c.getRazonSocial(), c.getNombreComercial(), c.getDireccion(), c.getUbigeo(),
                c.getDepartamento(), c.getProvincia(), c.getDistrito());
    }

    private static EmisorDto dto(Emisor e) {
        return new EmisorDto(e.ruc(), e.razonSocial(), e.nombreComercial(), e.direccion(), e.ubigeo(),
                e.departamento(), e.provincia(), e.distrito());
    }

    private static String texto(String valor, String campo, int max) {
        if (valor == null || valor.isBlank()) {
            throw new IllegalArgumentException(campo + " es obligatorio");
        }
        String limpio = valor.trim().replaceAll("\\s+", " ");
        if (limpio.length() > max) {
            throw new IllegalArgumentException(campo + " admite como máximo " + max + " caracteres");
        }
        if (limpio.chars().anyMatch(ch -> ch < 0x20)) {
            throw new IllegalArgumentException(campo + " tiene caracteres no permitidos");
        }
        return limpio;
    }

    private static String recortar(String texto, int max) {
        return texto == null ? null : texto.length() > max ? texto.substring(0, max) : texto;
    }

    private static LocalDateTime ahora() {
        return LocalDateTime.now(ZoneId.of("America/Lima"));
    }
}
