# syntax=docker/dockerfile:1
# Servicio de ingesta MQTT. Contexto de build: esta carpeta (services/ingestion).
#   docker build -t emsafe-ingestion services/ingestion
# Sin base de datos: ~180 MB de heap le sobran (0,25 vCPU / 0,5 GiB en Container Apps).
FROM maven:3.9-eclipse-temurin-17 AS build
WORKDIR /build
COPY pom.xml .
RUN mvn -B dependency:go-offline
COPY src ./src
RUN mvn -B clean package -DskipTests && mv target/emsafe-ingestion.jar target/app.jar

FROM eclipse-temurin:17-jre AS runtime
RUN groupadd --system --gid 1001 emsafe \
    && useradd --system --uid 1001 --gid emsafe --home /app emsafe
WORKDIR /app
COPY --from=build --chown=emsafe:emsafe /build/target/app.jar ./app.jar
USER emsafe
ENV SERVER_PORT=8091 \
    JAVA_OPTS="-XX:MaxRAMPercentage=70 -XX:+UseSerialGC -XX:+ExitOnOutOfMemoryError"
EXPOSE 8091
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar /app/app.jar"]
