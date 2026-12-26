# Build from the project root: docker build -f notification-service/Dockerfile .
FROM maven:3.9-eclipse-temurin-21-alpine@sha256:308cba8b638ed7e4658cea3f8399066219466211c805f6d5728c3c9c7614661b AS build
WORKDIR /app
COPY pom.xml ./
COPY common/pom.xml common/
COPY api-gateway/pom.xml api-gateway/
COPY reconciliation-worker/pom.xml reconciliation-worker/
COPY audit-service/pom.xml audit-service/
COPY notification-service/pom.xml notification-service/
COPY common/src/ common/src/
COPY notification-service/src/ notification-service/src/
RUN --mount=type=cache,target=/root/.m2 mvn -B -q package -pl notification-service -am -DskipTests \
    && java -Djarmode=tools -jar notification-service/target/notification-service-*.jar extract --layers --destination /extracted

FROM eclipse-temurin:21-jre-alpine@sha256:5d7689f47d670aca766b9503a70bccc2d73b4eb9221ae8f714ae958313c4ce70
# Security fixes that are newer than the base image
RUN apk upgrade --no-cache
RUN addgroup -S finops && adduser -S -G finops -u 1001 finops
WORKDIR /app
# The libraries change less often than the code, so they are a layer of their own
COPY --from=build /extracted/dependencies/ ./
COPY --from=build /extracted/spring-boot-loader/ ./
COPY --from=build /extracted/snapshot-dependencies/ ./
COPY --from=build /extracted/application/ ./
USER 1001
# Java needs about 300 MB on top of the heap. With 75% for the heap, Kubernetes killed pods under load
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=60.0 -XX:+ExitOnOutOfMemoryError"
EXPOSE 8082
HEALTHCHECK --interval=30s --timeout=5s --start-period=60s --retries=3 \
    CMD wget -qO- http://localhost:8082/actuator/health/liveness || exit 1
ENTRYPOINT ["sh", "-c", "exec java -jar notification-service-*.jar"]
