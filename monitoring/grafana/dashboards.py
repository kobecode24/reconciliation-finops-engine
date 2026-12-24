#!/usr/bin/env python3
"""Writes the Grafana dashboards. Change this file and run "make dashboards", not the JSON files.

Every query was checked against the metrics of the running system: scripts/check_dashboards.py
"""
import json
from pathlib import Path

OUT = Path(__file__).parent / "provisioning/dashboards/json"
PROMETHEUS = {"type": "prometheus", "uid": "prometheus"}
BLUE, ORANGE, AQUA, YELLOW, MAGENTA, GREEN, VIOLET, RED = (
    "#338ced", "#e76624", "#00a888", "#d28e05", "#e24d8b", "#0aac23", "#9887ef", "#eb6263")
FIXED = {
    "api-gateway": BLUE, "reconciliation-worker": ORANGE, "notification-service": AQUA, "audit-service": YELLOW,
    "REFERENCE": BLUE, "EXACT": ORANGE, "TOLERANCE": AQUA, "AGGREGATE": YELLOW, "FX": MAGENTA, "AI": VIOLET,
    "COMPLETED": BLUE, "REFUSED": YELLOW, "ERROR": RED, "ImportWorkflow": BLUE, "RunWorkflow": ORANGE,
}
API = 'service="api-gateway",uri!~"/actuator.*",outcome!="UNKNOWN"'
LINKS = [
    {"title": title, "type": "link", "url": f"/d/{uid}", "icon": "dashboard", "keepTime": True}
    for title, uid in [("Overview", "finops-overview"), ("SLOs", "finops-slo"), ("Services", "finops-services"),
                       ("JVM", "finops-jvm"), ("Kafka", "finops-kafka"), ("Temporal", "finops-temporal"),
                       ("PostgreSQL", "finops-postgres"), ("Cost", "finops-cost")]
]


def panel(kind, title, width, height, queries, unit="short", description="", colors=None, **options):
    """queries: list of (promql, legend)"""
    defaults = {"unit": unit, "color": {"mode": "palette-classic"}, "custom": {}}
    if kind == "timeseries":
        defaults["custom"] = {"lineWidth": 2, "fillOpacity": 0, "showPoints": "never", "spanNulls": True}
        if options.pop("stack", False):
            defaults["custom"].update(fillOpacity=70, lineWidth=0, stacking={"mode": "normal", "group": "A"})
    thresholds = options.pop("thresholds", None)
    if thresholds:
        steps = [{"color": color, "value": value} for value, color in thresholds]
        defaults.update(thresholds={"mode": "absolute", "steps": steps}, color={"mode": "thresholds"})
    for key in ("min", "max", "decimals"):
        if key in options:
            defaults[key] = options.pop(key)
    overrides = [{"matcher": {"id": "byName", "options": name},
                  "properties": [{"id": "color", "value": {"mode": "fixed", "fixedColor": color}}]}
                 for name, color in {**FIXED, **(colors or {})}.items()] if kind == "timeseries" else []
    instant = kind in ("stat", "gauge", "bargauge", "table")
    settings = {
        "timeseries": {"legend": {"displayMode": "list", "placement": "bottom", "showLegend": len(queries) > 1 or "{{" in queries[0][1]},
                       "tooltip": {"mode": "multi", "sort": "desc"}},
        "stat": {"reduceOptions": {"calcs": ["lastNotNull"]}, "colorMode": "value", "graphMode": "none"},
        "gauge": {"reduceOptions": {"calcs": ["lastNotNull"]}},
        "bargauge": {"reduceOptions": {"calcs": ["lastNotNull"]}, "orientation": "horizontal", "displayMode": "basic"},
    }.get(kind, {})
    return {
        "type": kind, "title": title, "description": description, "datasource": PROMETHEUS,
        "gridPos": {"w": width, "h": height},
        "fieldConfig": {"defaults": defaults, "overrides": overrides}, "options": {**settings, **options},
        "targets": [{"refId": chr(65 + i), "datasource": PROMETHEUS, "expr": expr, "legendFormat": legend, "instant": instant,
                     "range": not instant} for i, (expr, legend) in enumerate(queries)],
    }


def line(title, queries, unit="short", width=12, **options):
    return panel("timeseries", title, width, 8, queries, unit, **options)


def stat(title, expr, unit="short", width=4, **options):
    return panel("stat", title, width, 4, [(expr, "")], unit, **options)


def row(title):
    return {"type": "row", "title": title, "gridPos": {"w": 24, "h": 1}, "panels": [], "collapsed": False}


def dashboard(uid, title, panels, refresh="30s", time="now-1h"):
    x = y = line_height = 0
    for i, p in enumerate(panels, 1):
        size = p["gridPos"]
        if x + size["w"] > 24:
            x, y, line_height = 0, y + line_height, 0
        size.update(x=x, y=y)
        x, line_height = x + size["w"], max(line_height, size["h"])
        p["id"] = i
    content = {"uid": uid, "title": title, "tags": ["finops"], "timezone": "browser", "schemaVersion": 41, "refresh": refresh,
               "time": {"from": time, "to": "now"}, "links": LINKS, "panels": panels, "editable": False}
    OUT.mkdir(parents=True, exist_ok=True)
    (OUT / f"{uid}.json").write_text(json.dumps(content, indent=1) + "\n")


GOOD_IS_LOW = [(None, GREEN), (1, YELLOW)]
MATCHED = 'sum(increase(finops_transactions_matched_total{result="matched"}[$__range]))'
UNMATCHED = "sum(increase(finops_transactions_unmatched_total[$__range]))"
DISCREPANT = 'sum(increase(finops_transactions_matched_total{result="discrepancy"}[$__range]))'

dashboard("finops-overview", "FinOps: Overview", [
    stat("Matched", f"{MATCHED} / ({MATCHED} + ({UNMATCHED} or vector(0)) + ({DISCREPANT} or vector(0)))", "percentunit", decimals=1,
         description="Transactions the rules matched, of all they looked at in this time"),
    stat("Transactions imported", "sum(increase(finops_transactions_imported_total[$__range]))", decimals=0),
    stat("Open items", "max(finops_breaks_open)"),
    stat("Overdue", "max(finops_breaks_overdue)", thresholds=GOOD_IS_LOW),
    stat("To be approved", "max(finops_proposals_pending)"),
    stat("Alerts firing", 'count(ALERTS{alertstate="firing"}) or vector(0)', thresholds=[(None, GREEN), (1, RED)]),
    line("Transactions matched per minute, by rule",
         [('sum by (rule) (rate(finops_transactions_matched_total{result="matched"}[5m])) * 60', "{{rule}}")], stack=True),
    line("Why transactions stay open, per minute",
         [("sum by (reason) (rate(finops_transactions_unmatched_total[5m])) * 60", "{{reason}}")], stack=True),
    line("Open items", [("max(finops_breaks_open)", "Open"), ("max(finops_breaks_overdue)", "Overdue")],
         colors={"Open": BLUE, "Overdue": ORANGE}, min=0),
    line("Imports and reconciliations per minute",
         [('sum by (result) (rate(finops_work_finished_total[5m])) * 60', "{{result}}")],
         min=0),
    row("Suggestions of the language model"),
    stat("Accepted by people",
         'sum(increase(finops_proposals_decided_total{rule="AI",result="CONFIRMED"}[$__range]))'
         ' / sum(increase(finops_proposals_decided_total{rule="AI"}[$__range]))', "percentunit", width=6,
         description="The real precision. Compare it with docs/ai-evaluation.md"),
    stat("Median time per question", "histogram_quantile(0.5, sum by (le) (increase(finops_ai_answer_seconds_bucket[$__range])))", "s", width=6),
    line("Questions per minute, by result", [("sum by (result) (rate(finops_ai_questions_total[5m])) * 60", "{{result}}")], stack=True),
])

SLOS = [("api-availability", "Availability", "99.9% of the requests succeed"),
        ("api-latency", "Latency", "99% are answered in 500 ms"),
        ("reconciliation-success", "Reconciliation", "99.5% of imports and runs finish")]
panels = []
for slo, name, objective in SLOS:
    selector = f'sloth_slo="{slo}"'
    panels += [
        row(f"{name}: {objective}"),
        stat("Error budget left, 30 days", f"slo:period_error_budget_remaining:ratio{{{selector}}}", "percentunit", width=6,
             thresholds=[(None, RED), (0, YELLOW), (0.25, GREEN)], decimals=1),
        panel("timeseries", "How fast the budget is used (1 = it lasts exactly 30 days)", 18, 7,
              [(f"slo:current_burn_rate:ratio{{{selector}}}", "last 5 minutes"),
               (f"slo:period_burn_rate:ratio{{{selector}}}", "average of 30 days")],
              colors={"last 5 minutes": BLUE, "average of 30 days": ORANGE}, min=0),
    ]
dashboard("finops-slo", "FinOps: Service level objectives", panels, time="now-24h")

dashboard("finops-services", "FinOps: Services", [
    stat("Requests per second", f"sum(rate(http_server_requests_seconds_count{{{API}}}[5m]))", "reqps", width=6, decimals=1),
    stat("Errors", f'(sum(rate(http_server_requests_seconds_count{{{API},outcome="SERVER_ERROR"}}[5m])) or vector(0))'
         f' / sum(rate(http_server_requests_seconds_count{{{API}}}[5m]))', "percentunit", width=6, thresholds=[(None, GREEN), (0.001, RED)]),
    stat("P99", f"histogram_quantile(0.99, sum by (le) (rate(http_server_requests_seconds_bucket{{{API}}}[5m])))", "s", width=6),
    stat("Services running", 'sum(up{job="finops-services"})', width=6, thresholds=[(None, RED), (4, GREEN)]),
    line("Requests per second", [('sum by (service) (rate(http_server_requests_seconds_count{uri!~"/actuator.*"}[5m]))', "{{service}}")], "reqps"),
    line("Failed requests per second", [('sum by (service, status) (rate(http_server_requests_seconds_count{outcome="SERVER_ERROR"}[5m]))', "{{service}} {{status}}")], "reqps"),
    line("Time per request at the gateway",
         [(f"histogram_quantile({q}, sum by (le) (rate(http_server_requests_seconds_bucket{{{API}}}[5m])))", name)
          for q, name in ((0.5, "Median"), (0.95, "P95"), (0.99, "P99"))], "s", colors={"Median": BLUE, "P95": ORANGE, "P99": AQUA}, min=0),
    line("Slowest endpoints of the worker, P95",
         [('topk(5, histogram_quantile(0.95, sum by (le, method, uri) (rate(http_server_requests_seconds_bucket{service="reconciliation-worker",uri!~"/actuator.*"}[5m]))))', "{{method}} {{uri}}")], "s"),
    line("Database connections in use", [("sum by (service, pool) (hikaricp_connections_active)", "{{service}} {{pool}}")], min=0),
    line("Requests waiting for a database connection", [("sum by (service, pool) (hikaricp_connections_pending)", "{{service}} {{pool}}")], min=0),
])

dashboard("finops-jvm", "FinOps: JVM", [
    line("Heap after garbage collection", [('sum by (service) (jvm_memory_used_after_last_gc_bytes{area="heap"})', "{{service}}")], "bytes", min=0),
    line("Heap in use, share of the maximum",
         [('sum by (service) (jvm_memory_used_bytes{area="heap"}) / sum by (service) (jvm_memory_max_bytes{area="heap"} > 0)', "{{service}}")], "percentunit", min=0, max=1),
    line("Time spent in garbage collection", [("sum by (service) (rate(jvm_gc_pause_seconds_sum[5m]))", "{{service}}")], "percentunit", min=0),
    line("CPU in use", [("process_cpu_usage", "{{service}}")], "percentunit", min=0),
    line("Threads", [("jvm_threads_live_threads", "{{service}}")], min=0),
    line("Log messages of level ERROR per minute", [('sum by (service) (rate(logback_events_total{level="error"}[5m])) * 60', "{{service}}")], min=0),
])

dashboard("finops-kafka", "FinOps: Kafka", [
    stat("Messages behind", "sum(kafka_consumer_fetch_manager_records_lag)", width=8, thresholds=[(None, GREEN), (1000, RED)]),
    stat("Events waiting in the outbox", "max(finops_outbox_pending)", width=8, thresholds=[(None, GREEN), (1000, RED)]),
    # A counter that appears with its first message has no increase yet, so its value counts
    stat("Dead letters", "sum((finops_dlq_received_total unless finops_dlq_received_total offset $__range)"
         " or increase(finops_dlq_received_total[$__range])) or vector(0)", width=8, thresholds=[(None, GREEN), (1, RED)], decimals=0),
    line("Messages behind, by consumer and topic", [("sum by (service, topic) (kafka_consumer_fetch_manager_records_lag)", "{{service}} {{topic}}")], min=0),
    line("Messages read per second", [("sum by (service, topic) (rate(kafka_consumer_fetch_manager_records_consumed_total[5m]))", "{{service}} {{topic}}")], min=0),
    line("Messages sent per second", [("sum by (service, topic) (rate(kafka_producer_topic_record_send_total[5m]))", "{{service}} {{topic}}")], min=0),
    line("Average time per message",
         [("sum by (service) (rate(spring_kafka_listener_seconds_sum[5m])) / sum by (service) (rate(spring_kafka_listener_seconds_count[5m]))", "{{service}}")], "s", min=0),
    line("Outbox", [("max(finops_outbox_pending)", "Waiting")], min=0),
    line("Consumer groups that rearranged themselves, per hour", [("sum by (service) (rate(kafka_consumer_coordinator_rebalance_total[15m])) * 3600", "{{service}}")], min=0),
])

QUEUE = 'worker_type="ActivityWorker"'
dashboard("finops-temporal", "FinOps: Temporal", [
    stat("Workflows finished", "sum(increase(temporal_workflow_completed_total[$__range])) or vector(0)", width=8, decimals=0),
    stat("Workflows failed", "sum(increase(temporal_workflow_failed_total[$__range])) or vector(0)", width=8, decimals=0,
         description="Also files that the user has to repair"),
    stat("Steps repeated after an error", "sum(increase(temporal_activity_execution_failed_total[$__range])) or vector(0)", width=8, decimals=0),
    line("Workflows finished per minute", [("sum by (workflow_type) (rate(temporal_workflow_completed_total[5m])) * 60", "{{workflow_type}}")], min=0),
    line("Workflows failed per minute", [("sum by (workflow_type) (rate(temporal_workflow_failed_total[5m])) * 60", "{{workflow_type}}")], min=0),
    line("Time per step, P95",
         [("histogram_quantile(0.95, sum by (le, activity_type) (rate(temporal_activity_execution_latency_seconds_bucket[5m])))", "{{activity_type}}")], "s", min=0),
    line("Steps failed per minute", [("sum by (activity_type) (rate(temporal_activity_execution_failed_total[5m])) * 60", "{{activity_type}}")], min=0),
    line("Time until a worker takes a step, P95",
         [("histogram_quantile(0.95, sum by (le) (rate(temporal_activity_schedule_to_start_latency_seconds_bucket[5m])))", "Wait")], "s", min=0,
         description="Grows when there are too few workers"),
    line("Free places for steps", [(f"min by (service) (temporal_worker_task_slots_available{{{QUEUE}}})", "{{service}}")], min=0),
])

DB = 'datname="finops"'
dashboard("finops-postgres", "FinOps: PostgreSQL", [
    stat("Reachable", "pg_up", width=6, thresholds=[(None, RED), (1, GREEN)]),
    stat("Connections", f"sum(pg_stat_activity_count{{{DB}}})", width=6),
    stat("Read from memory", f"rate(pg_stat_database_blks_hit{{{DB}}}[5m]) / (rate(pg_stat_database_blks_hit{{{DB}}}[5m]) + rate(pg_stat_database_blks_read{{{DB}}}[5m]) > 0)",
         "percentunit", width=6, thresholds=[(None, RED), (0.9, YELLOW), (0.99, GREEN)], decimals=1),
    stat("Size", f"pg_database_size_bytes{{{DB}}}", "bytes", width=6),
    line("Connections by state", [(f"sum by (state) (pg_stat_activity_count{{{DB}}})", "{{state}}")], min=0),
    line("Longest transaction", [(f"max(pg_stat_activity_max_tx_duration{{{DB}}})", "Longest")], "s", min=0),
    line("Transactions per second", [(f"rate(pg_stat_database_xact_commit{{{DB}}}[5m])", "Committed"), (f"rate(pg_stat_database_xact_rollback{{{DB}}}[5m])", "Rolled back")],
         colors={"Committed": BLUE, "Rolled back": ORANGE}, min=0),
    line("Rows per second", [(f"rate(pg_stat_database_tup_inserted{{{DB}}}[5m])", "Inserted"), (f"rate(pg_stat_database_tup_updated{{{DB}}}[5m])", "Updated"),
                             (f"rate(pg_stat_database_tup_deleted{{{DB}}}[5m])", "Deleted")], colors={"Inserted": BLUE, "Updated": ORANGE, "Deleted": AQUA}, min=0),
    line("Deadlocks", [(f"increase(pg_stat_database_deadlocks{{{DB}}}[5m])", "Deadlocks")], min=0),
    line("Rows that wait for VACUUM, largest tables", [("topk(5, pg_stat_user_tables_n_dead_tup)", "{{relname}}")], min=0),
])

# OpenCost writes the hourly price of every node and what every container has reserved or used
POD = 'namespace="finops",container!=""'
# "worker-5d8f-x2k" belongs to "worker", and "kafka-0" to "kafka"
BY_NAME = "sum by (label) (label_replace(label_replace(%s, 'label', '$1', 'pod', '(.*)-[^-]+-[^-]+'), 'label', '$1', 'pod', '(.+)-[0-9]+'))"
CPU = BY_NAME % f"avg_over_time(container_cpu_allocation{{{POD}}}[1h]) * on (node) group_left () node_cpu_hourly_cost"
RAM = BY_NAME % f"avg_over_time(container_memory_allocation_bytes{{{POD}}}[1h]) / 1024^3 * on (node) group_left () node_ram_hourly_cost"
TOTAL = f"(sum({CPU}) + sum({RAM}))"
dashboard("finops-cost", "FinOps: Cost", [
    stat("Per month at this rate", f"{TOTAL} * 730", "currencyUSD", width=6, decimals=2,
         description="CPU and memory of the services. Without disks, network and the AWS services outside of the cluster"),
    stat("Per 1,000 transactions, last hour", f"{TOTAL} / (sum(increase(finops_transactions_imported_total[1h])) / 1000 > 0)", "currencyUSD", width=6, decimals=4),
    stat("Transactions, last hour", "sum(increase(finops_transactions_imported_total[1h]))", width=6, decimals=0),
    stat("Nodes per hour", "sum(node_total_hourly_cost)", "currencyUSD", width=6, decimals=3),
    line("Cost per hour, by service", [(f"{CPU} + {RAM}", "{{label}}")], "currencyUSD", stack=True, min=0),
    line("Cost per 1,000 transactions", [(f"{TOTAL} / (sum(increase(finops_transactions_imported_total[1h])) / 1000 > 0)", "Cost")], "currencyUSD", min=0),
], refresh="5m", time="now-24h")
