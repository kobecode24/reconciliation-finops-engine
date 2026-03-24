# Context: project root (for multi-module Maven parent pom access)
FROM maven:3.9-eclipse-temurin-21-alpine AS builder
WORKDIR /app
COPY pom.xml ./
COPY api-gateway/pom.xml ./api-gateway/
COPY reconciliation-worker/pom.xml ./reconciliation-worker/
COPY audit-service/pom.xml ./audit-service/
COPY notification-service/pom.xml ./notification-service/
RUN mvn dependency:go-offline -pl reconciliation-worker -am -B -q || true
COPY reconciliation-worker/src/ ./reconciliation-worker/src/
RUN mvn clean package -pl reconciliation-worker -am -DskipTests -B -q

FROM eclipse-temurin:21-jre-alpine AS optimizer
WORKDIR /app
COPY --from=builder /app/reconciliation-worker/target/*.jar app.jar
RUN java -XX:ArchiveClassesAtExit=application.jsa \
    -Dspring.context.exit=onRefresh \
    -jar app.jar || true

FROM eclipse-temurin:21-jre-alpine
WORKDIR /app
RUN addgroup -S finops && adduser -S -G finops finops
COPY --from=optimizer /app/app.jar .
COPY --from=optimizer /app/application.jsa .
USER finops
ENV JAVA_OPTS="-XX:SharedArchiveFile=application.jsa -XX:+UseContainerSupport -XX:MaxRAMPercentage=75.0 -XX:InitialRAMPercentage=50.0 -XX:+UseZGC -XX:+ZGenerational -XX:ConcGCThreads=2 -XX:+HeapDumpOnOutOfMemoryError -XX:HeapDumpPath=/tmp/heapdump.hprof"
EXPOSE 8081
HEALTHCHECK --interval=30s --timeout=5s --start-period=60s --retries=3 \
    CMD wget -qO- http://localhost:8081/actuator/health/liveness || exit 1
ENTRYPOINT ["sh", "-c", "java $JAVA_OPTS -jar app.jar"]
