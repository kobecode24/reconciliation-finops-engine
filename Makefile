# ═══════════════════════════════════════════════════════════════
#  FinOps Reconciliation Engine — Makefile
# ═══════════════════════════════════════════════════════════════

.PHONY: build test clean infra-up infra-down infra-restart \
        run-gateway run-worker run-audit run-notification \
        docker-build docker-push logs

# ── Build ─────────────────────────────────────────────────────

build:
	mvn clean package -DskipTests

compile:
	mvn clean compile

test:
	mvn clean verify

clean:
	mvn clean

# ── Infrastructure ────────────────────────────────────────────

infra-up:
	docker-compose up -d

infra-down:
	docker-compose down

infra-restart:
	docker-compose down && docker-compose up -d

infra-destroy:
	docker-compose down -v --remove-orphans

infra-logs:
	docker-compose logs -f --tail=100

# ── Run Services (dev profile) ────────────────────────────────

run-gateway:
	mvn spring-boot:run -pl api-gateway -Dspring-boot.run.profiles=dev

run-worker:
	mvn spring-boot:run -pl reconciliation-worker -Dspring-boot.run.profiles=dev

run-audit:
	mvn spring-boot:run -pl audit-service -Dspring-boot.run.profiles=dev

run-notification:
	mvn spring-boot:run -pl notification-service -Dspring-boot.run.profiles=dev

# ── Docker Build ──────────────────────────────────────────────

docker-build: build
	docker build -t finops/api-gateway:latest ./api-gateway
	docker build -t finops/reconciliation-worker:latest ./reconciliation-worker
	docker build -t finops/audit-service:latest ./audit-service
	docker build -t finops/notification-service:latest ./notification-service

# ── Monitoring ────────────────────────────────────────────────

logs:
	docker-compose logs -f $(SERVICE)

status:
	docker-compose ps
