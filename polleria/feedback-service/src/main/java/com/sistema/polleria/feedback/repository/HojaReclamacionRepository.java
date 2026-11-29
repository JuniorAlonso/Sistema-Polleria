package com.sistema.polleria.feedback.repository;

import com.sistema.polleria.feedback.entity.HojaReclamacion;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.List;

public interface HojaReclamacionRepository extends JpaRepository<HojaReclamacion, Long> {

    @Query("SELECT COUNT(h) FROM HojaReclamacion h WHERE h.ipOrigen = :ip AND h.creadoEn >= :desde")
    long countByIpOrigenAndCreadoEnAfter(@Param("ip") String ip, @Param("desde") LocalDateTime desde);

    @Query("SELECT COUNT(h) FROM HojaReclamacion h WHERE h.creadoEn >= :desde")
    long countByCreadoEnAfter(@Param("desde") LocalDateTime desde);

    @Query("SELECT COUNT(h) FROM HojaReclamacion h WHERE h.email = :email AND h.creadoEn >= :desde")
    long countByEmailAndCreadoEnAfter(@Param("email") String email, @Param("desde") LocalDateTime desde);

    @Query("SELECT h FROM HojaReclamacion h WHERE h.copiaEnviadaEn IS NULL AND h.copiaIntentos < 5 AND h.creadoEn <= :umbral ORDER BY h.creadoEn")
    List<HojaReclamacion> findCopiaPendiente(@Param("umbral") LocalDateTime umbral);

    @Query("SELECT h FROM HojaReclamacion h WHERE h.respuesta IS NOT NULL AND h.respuestaEnviadaEn IS NULL AND h.respuestaIntentos < 5 ORDER BY h.respondidoEn")
    List<HojaReclamacion> findRespuestaPendiente();

    List<HojaReclamacion> findAllByOrderByVenceEnAsc();
}
