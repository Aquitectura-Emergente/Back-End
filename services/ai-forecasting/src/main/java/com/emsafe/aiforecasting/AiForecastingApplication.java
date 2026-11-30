package com.emsafe.aiforecasting;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Microservicio AI Forecasting &amp; Analytics de EMSafe.
 *
 * <p>Escanea {@code com.emsafe} para recoger también {@code com.emsafe.shared} (las copias de
 * {@code ApiResponse}, {@code PageResponse} y las excepciones base del monolito: el contrato HTTP de
 * respuestas es el mismo para el front).</p>
 *
 * <p>Su base de datos es propia ({@code emsafe_aiforecasting}). Lo que sabe de los demás contextos lo
 * recibe por su inbox o lo pregunta a {@code /internal/**} del monolito.</p>
 */
@SpringBootApplication(scanBasePackages = "com.emsafe")
@ConfigurationPropertiesScan("com.emsafe.aiforecasting")
@EnableScheduling
public class AiForecastingApplication {

    public static void main(String[] args) {
        SpringApplication.run(AiForecastingApplication.class, args);
    }
}
