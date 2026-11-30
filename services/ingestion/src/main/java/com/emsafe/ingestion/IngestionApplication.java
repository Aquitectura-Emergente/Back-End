package com.emsafe.ingestion;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

/**
 * Servicio de ingesta MQTT de EMSafe (Device Management, AD-18).
 *
 * <p>Se suscribe al broker con las mismas suscripciones compartidas que usaba el
 * perfil {@code ingestion} del monolito, valida el <b>contrato</b> de cada mensaje
 * (forma, campos obligatorios, fechas) y lo reenvía al monolito por HTTP. Las
 * reglas de <b>negocio</b> —organización registrada, dispositivo de esa
 * organización, deduplicación por {@code ReadingIdentity}— se quedan en el
 * monolito, que es el dueño de los datos.</p>
 *
 * <p>Por qué existe como servicio aparte: es el único componente cuya carga crece
 * con el número de dispositivos, así que se escala por separado (las
 * suscripciones {@code $share} reparten los mensajes entre réplicas).</p>
 */
@SpringBootApplication
@ConfigurationPropertiesScan
public class IngestionApplication {

    public static void main(String[] args) {
        SpringApplication.run(IngestionApplication.class, args);
    }
}
