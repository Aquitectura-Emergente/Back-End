# syntax=docker/dockerfile:1
# Microservicio AI Forecasting. Contexto de build: esta carpeta (services/ai-forecasting).
#   docker build -t emsafe-ai-forecasting services/ai-forecasting
FROM maven:3.9-eclipse-temurin-17 AS build
WORKDIR /build
COPY pom.xml .
RUN mvn -B dependency:go-offline
COPY src ./src
RUN mvn -B clean package -DskipTests && mv target/emsafe-ai-forecasting.jar target/app.jar

FROM eclipse-temurin:17-jre AS runtime
RUN groupadd --system --gid 1001 emsafe \
    && useradd --system --uid 1001 --gid emsafe --home /app emsafe
WORKDIR /app
COPY --from=build --chown=emsafe:emsafe /build/target/app.jar ./app.jar
USER emsafe
ENV SPRING_PROFILES_ACTIVE=prod \
    SERVER_PORT=8090 \
    JAVA_OPTS="-XX:MaxRAMPercentage=70 -XX:+UseSerialGC -XX:+ExitOnOutOfMemoryError"
EXPOSE 8090
HEALTHCHECK --interval=30s --timeout=5s --start-period=90s --retries=5 \
    CMD bash -c 'cat < /dev/null > /dev/tcp/127.0.0.1/8090' || exit 1
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar /app/app.jar"]
