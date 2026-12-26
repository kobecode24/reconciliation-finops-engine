# Build from the project root: docker build -f reconciliation-worker/Dockerfile .
FROM maven:3.9-eclipse-temurin-21-alpine@sha256:308cba8b638ed7e4658cea3f8399066219466211c805f6d5728c3c9c7614661b AS build
WORKDIR /app
COPY pom.xml ./
COPY common/pom.xml common/
COPY api-gateway/pom.xml api-gateway/
COPY reconciliation-worker/pom.xml reconciliation-worker/
COPY audit-service/pom.xml audit-service/
COPY notification-service/pom.xml notification-service/
COPY common/src/ common/src/
COPY reconciliation-worker/src/ reconciliation-worker/src/
RUN --mount=type=cache,target=/root/.m2 mvn -B -q package -pl reconciliation-worker -am -DskipTests \
    && java -Djarmode=tools -jar reconciliation-worker/target/reconciliation-worker-*.jar extract --layers --destination /extracted

FROM eclipse-temurin:21-jre-noble@sha256:24993b031606539deb2743c4623a63285995177fcabbf8f99378a241dddab5f7
# Reads the text of scanned statements
RUN apt-get update -q && apt-get upgrade -y -q \
    && apt-get install -y -q --no-install-recommends tesseract-ocr tesseract-ocr-deu tesseract-ocr-fra tesseract-ocr-spa tesseract-ocr-por \
    && rm -rf /var/lib/apt/lists/* \
    && useradd --system --uid 1001 --user-group finops
WORKDIR /app
# The libraries change less often than the code, so they are a layer of their own
COPY --from=build /extracted/dependencies/ ./
COPY --from=build /extracted/spring-boot-loader/ ./
COPY --from=build /extracted/snapshot-dependencies/ ./
COPY --from=build /extracted/application/ ./
USER 1001
# Java needs about 300 MB on top of the heap. With 75% for the heap, Kubernetes killed pods under load
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=60.0 -XX:+ExitOnOutOfMemoryError"
EXPOSE 8081
HEALTHCHECK --interval=30s --timeout=5s --start-period=60s --retries=3 \
    CMD wget -qO- http://localhost:8081/actuator/health/liveness || exit 1
ENTRYPOINT ["sh", "-c", "exec java -jar reconciliation-worker-*.jar"]
