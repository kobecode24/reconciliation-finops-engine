# ── Stage 1: Build JAR ──────────────────────────────────────
# Context: project root (for multi-module Maven parent pom access)
FROM maven:3.9-eclipse-temurin-21-alpine AS builder
WORKDIR /app
# Copy parent pom first (dependency caching layer)
COPY pom.xml ./
# Copy all module poms (Maven needs them to resolve the reactor)
COPY api-gateway/pom.xml ./api-gateway/
COPY reconciliation-worker/pom.xml ./reconciliation-worker/
COPY audit-service/pom.xml ./audit-service/
COPY notification-service/pom.xml ./notification-service/
# Download dependencies (cached unless poms change)
RUN mvn dependency:go-offline -pl api-gateway -am -B -q || true
# Copy source and build
COPY api-gateway/src/ ./api-gateway/src/
RUN mvn clean package -pl api-gateway -am -DskipTests -B -q

# ── Stage 2: CDS Training (Optimizer) ──────────────────────
FROM eclipse-temurin:21-jre-alpine AS optimizer
WORKDIR /app
COPY --from=builder /app/api-gateway/target/*.jar app.jar
RUN java -XX:ArchiveClassesAtExit=application.jsa \
    -Dspring.context.exit=onRefresh \
    -jar app.jar || true

# ── Stage 3: Runtime ───────────────────────────────────────
FROM eclipse-temurin:21-jre-alpine
WORKDIR /app

RUN addgroup -S finops && adduser -S -G finops finops

COPY --from=optimizer /app/app.jar .
COPY --from=optimizer /app/application.jsa .

USER finops

ENV JAVA_OPTS="-XX:SharedArchiveFile=application.jsa \
    -XX:+UseContainerSupport \
    -XX:MaxRAMPercentage=75.0 \
    -XX:InitialRAMPercentage=50.0 \
    -XX:+UseG1GC \
    -XX:+ExitOnOutOfMemoryError \
    -XX:+HeapDumpOnOutOfMemoryError \
    -XX:HeapDumpPath=/tmp/heapdump.hprof"

EXPOSE 8080

HEALTHCHECK --interval=30s --timeout=5s --start-period=60s --retries=3 \
    CMD wget -qO- http://localhost:8080/actuator/health/liveness || exit 1

ENTRYPOINT ["sh", "-c", "java $JAVA_OPTS -jar app.jar"]
