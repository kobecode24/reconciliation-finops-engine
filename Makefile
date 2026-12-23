.PHONY: up down build test services dashboard e2e

# Databases, Kafka, Keycloak and so on, without the language model and the monitoring
up:
	docker compose up -d --build --wait postgres redis minio kafka mailpit keycloak temporal temporal-ui synthetic-api
	docker compose up postgres-roles

down:
	docker compose down

build:
	mvn -B -q package -DskipTests

test:
	mvn -B verify
	cd dashboard && npm ci && npm run lint && npm run test:run
	cd data-synthesis-service && pip install -q -r requirements-dev.txt && python -m pytest

services:
	scripts/services.sh start

dashboard:
	cd dashboard && npm ci && npm run dev

e2e:
	cd dashboard && npm run test:e2e
