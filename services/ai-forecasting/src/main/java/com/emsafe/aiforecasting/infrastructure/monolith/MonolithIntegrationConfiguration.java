package com.emsafe.aiforecasting.infrastructure.monolith;

import com.emsafe.aiforecasting.application.ForecastingActorDirectory;
import com.emsafe.aiforecasting.domain.ports.ClosedSessionHistoryPort;
import com.emsafe.aiforecasting.domain.ports.OpenSessionPort;
import com.emsafe.aiforecasting.domain.ports.PositionCatalogPort;
import com.emsafe.aiforecasting.domain.ports.WorkerNamePort;
import com.emsafe.aiforecasting.infrastructure.AiForecastingConfiguration;
import com.emsafe.aiforecasting.infrastructure.security.ServiceJwt;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import java.time.Clock;

/**
 * Los adaptadores que hablan con el monolito. Cada puerto se declara con
 * {@code @ConditionalOnMissingBean} para que un test pueda sustituirlo por un doble.
 */
@Configuration
public class MonolithIntegrationConfiguration {

    @Bean
    ServiceJwt serviceJwt(@Value("${jwt.secret:}") String secret,
                          @Qualifier(AiForecastingConfiguration.CLOCK) Clock clock) {
        return new ServiceJwt(secret, "ai-forecasting", clock);
    }

    @Bean
    MonolithClient monolithClient(MonolithProperties props, ServiceJwt jwt, RestClient.Builder restClients) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(10_000);
        factory.setReadTimeout((int) props.timeoutMs());
        // El builder de Spring Boot trae el ObjectMapper del servicio: fechas ISO-8601, no números ni arrays.
        return new MonolithClient(restClients.baseUrl(props.url()).requestFactory(factory).build(), jwt);
    }

    @Bean
    @ConditionalOnMissingBean
    ForecastingActorDirectory forecastingActorDirectory(MonolithClient monolith,
                                                        @Qualifier(AiForecastingConfiguration.CLOCK) Clock clock) {
        return new MonolithForecastingActorDirectory(monolith, clock);
    }

    @Bean
    @ConditionalOnMissingBean
    OpenSessionPort openSessionPort(MonolithClient monolith) {
        return new MonolithCatalogAdapters.OpenSessions(monolith);
    }

    @Bean
    @ConditionalOnMissingBean
    ClosedSessionHistoryPort closedSessionHistoryPort(MonolithClient monolith) {
        return new MonolithCatalogAdapters.ClosedSessions(monolith);
    }

    @Bean
    @ConditionalOnMissingBean
    WorkerNamePort workerNamePort(MonolithClient monolith) {
        return new MonolithCatalogAdapters.WorkerNames(monolith);
    }

    @Bean
    @ConditionalOnMissingBean
    PositionCatalogPort positionCatalogPort(MonolithClient monolith) {
        return new MonolithCatalogAdapters.PositionNames(monolith);
    }

    @Bean
    @ConditionalOnMissingBean
    OccupationalHealthGateway occupationalHealthGateway(MonolithClient monolith) {
        return new OccupationalHealthGateway.Http(monolith);
    }
}
