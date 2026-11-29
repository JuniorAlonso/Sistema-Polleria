package com.sistema.polleria.feedback;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableAsync
@EnableScheduling
public class FeedbackServiceApplication {

    /**
     * Peru time for the whole service; the frontend reads timestamps without a zone
     * as Lima time.
     */
    public static final String ZONA_HORARIA = "America/Lima";

    public static void main(String[] args) {
        aplicarZonaHoraria();
        SpringApplication.run(FeedbackServiceApplication.class, args);
    }

    /**
     * Docker and Cloud Run run the JVM in UTC. Timestamps such as listoAt or
     * creadoEn travel without
     * a zone and the browser reads them as Lima time, so in UTC every timer on
     * screen was 5 hours
     * off. Set before Spring starts so every LocalDateTime.now() is Lima time.
     */
    public static void aplicarZonaHoraria() {
        java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone(ZONA_HORARIA));
    }
}
