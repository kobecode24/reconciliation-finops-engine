.PHONY: demo demo-down up down build test services dashboard e2e monitoring slo dashboards ai-eval mutation security-scan cluster cluster-down tour

# The whole system with sample data, only Docker is needed: http://localhost:8090, see demo/README.md
# With the real language model instead of recorded answers: make demo AI=real
demo:
	demo/demo.sh up

demo-down:
	demo/demo.sh down


# Databases, Kafka, Keycloak and so on, without the language model and the monitoring
up:
	docker compose up -d --build --wait postgres redis minio kafka mailpit keycloak temporal temporal-ui synthetic-api
	docker compose up postgres-roles temporal-namespace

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

# Prometheus, Grafana (http://localhost:3000), Tempo, Loki and the alerts to Slack
monitoring:
	test -f monitoring/alertmanager/slack-url || cp monitoring/alertmanager/slack-url.example monitoring/alertmanager/slack-url
	mkdir -p logs
	docker compose up -d otel-collector tempo loki prometheus alertmanager postgres-exporter grafana

# After a change of monitoring/slo/finops.yml. Needs Sloth: https://github.com/slok/sloth
slo:
	sloth generate -i monitoring/slo/finops.yml -o monitoring/prometheus/rules/slo.yml

# After a change of monitoring/grafana/dashboards.py
dashboards:
	python3 monitoring/grafana/dashboards.py

# Asks a real model about the labelled cases: make ai-eval MODEL=gemma4:e2b-it-qat
ai-eval:
	mvn -B -q test -pl common,reconciliation-worker -Dtest=AiEvaluation -Dsurefire.failIfNoSpecifiedTests=false -Dai.model=$(MODEL)
	python3 scripts/ai_report.py -v reconciliation-worker/target/ai/*.jsonl

# Changes the matching code in hundreds of ways: does a test fail each time? Report in target/pit-reports
mutation:
	mvn -B -q test-compile -Pmutation -pl common,reconciliation-worker

# Attacks the running system with OWASP ZAP, about 10 minutes. How to start the system for it: zap/scan.py
security-scan:
	python3 zap/scan.py

# Everything in a Kubernetes cluster on this machine. Then chaos/run.py breaks parts of it
cluster:
	k8s/cluster.sh up

cluster-down:
	k8s/cluster.sh down

# Uses the cluster like its users, breaks parts of it, and records all of it as a video: tour/finops-tour.mp4
# Needs the cluster of "make cluster" with the language model (k8s/README.md), Node.js and ffmpeg
tour:
	cd dashboard && npm ci && npx playwright install chromium
	node tour/tour.mjs
