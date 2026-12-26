"""Who may talk to whom. Everything else is refused: python3 k8s/platform/access.py writes access.yaml

Every line becomes two rules that work independently. The network rule (NetworkPolicy) looks at the
address of a pod. The mesh rule (AuthorizationPolicy) looks at the certificate of the caller, so an
address that somebody took over is not enough.
"""
from pathlib import Path

HERE = Path(__file__).resolve().parent

# name: (namespace, labels of the pods, service account)
PODS = {
    "public-gateway": ("gateway", {"gateway.networking.k8s.io/gateway-name": "public"}, "public-istio"),
    "dashboard": ("finops", {"app": "dashboard"}, "dashboard"),
    "api-gateway": ("finops", {"app": "api-gateway"}, "api-gateway"),
    "reconciliation-api": ("finops", {"app": "reconciliation-api"}, "reconciliation-api"),
    "reconciliation-worker": ("finops", {"app": "reconciliation-worker"}, "reconciliation-worker"),
    "audit-service": ("finops", {"app": "audit-service"}, "audit-service"),
    "notification-service": ("finops", {"app": "notification-service"}, "notification-service"),
    "synthetic-api": ("finops", {"app": "synthetic-api"}, "synthetic-api"),
    "opa": ("finops", {"app": "opa"}, "opa"),
    "postgres": ("finops", {"cnpg.io/cluster": "postgres"}, "postgres"),
    "kafka": ("finops", {"strimzi.io/name": "finops-kafka"}, "finops-kafka"),
    "temporal": ("finops", {"app": "temporal"}, "temporal"),
    "temporal-setup": ("finops", {"app": "temporal-setup"}, "temporal"),
    "temporal-ui": ("finops", {"app": "temporal-ui"}, "temporal-ui"),
    "keycloak": ("finops", {"app": "keycloak"}, "keycloak"),
    "keycloak-import": ("finops", {"app": "keycloak-realm-import"}, "keycloak"),
    "redis": ("finops", {"app": "redis"}, "redis"),
    "minio": ("finops", {"app": "minio"}, "minio"),
    "minio-setup": ("finops", {"app": "minio-setup"}, "minio"),
    "mailpit": ("finops", {"app": "mailpit"}, "mailpit"),
    "keycloak-operator": ("finops", {"app.kubernetes.io/name": "keycloak-operator"}, "keycloak-operator"),
    "postgres-operator": ("cnpg-system", {"app.kubernetes.io/name": "cloudnative-pg"}, "cnpg-manager"),
    "kafka-operator": ("strimzi", {"name": "strimzi-cluster-operator"}, "strimzi-cluster-operator"),
    "worker-operator": ("temporal-worker", {"app.kubernetes.io/name": "temporal-worker-controller"},
                        "temporal-worker-controller-service-account"),
    "autoscaler": ("keda", {"app": "keda-operator"}, "keda-operator"),
    "prometheus": ("finops-monitoring", {"app": "prometheus"}, "prometheus"),
    "postgres-exporter": ("finops", {"app": "postgres-exporter"}, "postgres-exporter"),
    "otel-collector": ("finops-monitoring", {"app": "otel-collector"}, "otel-collector"),
}
SERVICES = ["api-gateway", "reconciliation-api", "reconciliation-worker", "audit-service", "notification-service"]
CHECK_TOKENS = ["api-gateway", "reconciliation-api", "audit-service", "notification-service", "opa", "synthetic-api"]
USE_FILES = ["api-gateway", "reconciliation-api", "reconciliation-worker", "audit-service"]

# target: {port: callers}
CALLS = {
    "dashboard": {8080: ["public-gateway"]},
    "api-gateway": {8080: ["public-gateway", "prometheus"]},
    "reconciliation-api": {8081: ["api-gateway", "prometheus"]},
    "reconciliation-worker": {8081: ["prometheus"]},
    "audit-service": {8083: ["api-gateway", "prometheus"]},
    "notification-service": {8082: ["api-gateway", "prometheus"]},
    "synthetic-api": {8000: ["api-gateway"]},
    "opa": {9191: ["public-gateway"], 8282: ["prometheus"]},
    "postgres": {
        5432: ["reconciliation-api", "reconciliation-worker", "audit-service", "temporal", "temporal-setup",
               "keycloak", "keycloak-import", "postgres-exporter", "postgres", "postgres-operator"],
        8000: ["postgres-operator", "postgres"],
        9187: ["prometheus"],
    },
    "kafka": {
        9092: [*SERVICES, "synthetic-api", "kafka"], # itself for the command-line tools
        9090: ["kafka", "kafka-operator"],
        9091: ["kafka", "kafka-operator"],
        8443: ["kafka-operator"],
    },
    "temporal": {
        7233: ["reconciliation-api", "reconciliation-worker", "temporal-setup", "temporal-ui", "worker-operator", "autoscaler",
               "temporal"],
        **{port: ["temporal"] for port in (7234, 7235, 7239, 6933, 6934, 6935, 6939)},
        9090: ["prometheus"],
    },
    "temporal-ui": {8080: ["public-gateway"]},
    "keycloak": {8080: ["public-gateway", *CHECK_TOKENS, "keycloak-operator"], 9000: ["prometheus", "keycloak-operator"],
                 7800: ["keycloak"], 57800: ["keycloak"]},
    "postgres-exporter": {9187: ["prometheus"]},
    "redis": {6379: ["api-gateway", "synthetic-api"]},
    "minio": {9000: ["public-gateway", "minio", "minio-setup", "postgres", "synthetic-api", "prometheus", *USE_FILES]},
    "mailpit": {1025: ["notification-service"], 8025: ["public-gateway"]},
    "otel-collector": {4318: SERVICES, 4317: ["temporal"]},
    "prometheus": {9090: ["reconciliation-api"]}, # the page "System"
}
# These talk to Kubernetes itself, whose address differs in every cluster
KUBERNETES = ["postgres", "kafka", "keycloak-operator"]
# The internet, without the private networks: exchange rates and real S3, and mail and Slack
INTERNET = {"reconciliation-api": [443], "reconciliation-worker": [443], "api-gateway": [443], "audit-service": [443],
            "postgres": [443], "notification-service": [443, 587]}
# In AWS every machine has an agent at this address that gives a pod the rights of its service account (EKS Pod Identity)
AWS_LOGIN = "169.254.170.23/32"

TUNNEL = 15008  # the encrypted traffic of the mesh between two pods
KUBELET = "169.254.7.127/32"  # health checks, in the mesh they always come from this address


def yaml_map(items):
    return "{ " + ", ".join(f"{key}: {value}" for key, value in items.items()) + " }"


def peer(name):
    namespace, labels, _ = PODS[name]
    selector = f"podSelector: {{ matchLabels: {yaml_map(labels)} }}"
    return f"{{ namespaceSelector: {{ matchLabels: {{ kubernetes.io/metadata.name: {namespace} }} }}, {selector} }}"


def ports(numbers):
    return "[" + ", ".join(f"{{ port: {number} }}" for number in sorted(set(numbers))) + "]"


def ingress(target):
    callers = {}
    for port, names in CALLS[target].items():
        for name in names:
            callers.setdefault(name, []).append(port)
    rules = [f"    - {{ from: [{{ ipBlock: {{ cidr: {KUBELET} }} }}] }}"]
    for name, numbers in callers.items():
        rules += [f"    - from: [{peer(name)}]", f"      ports: {ports([*numbers, TUNNEL])}"]
    return rules


def egress(source):
    rules = []
    for target, numbers in CALLS.items():
        wanted = [number for number, names in numbers.items() if source in names]
        if wanted:
            rules += [f"    - to: [{peer(target)}]", f"      ports: {ports([*wanted, TUNNEL])}"]
    if source in KUBERNETES:
        rules.append("    - { ports: [{ port: 443 }, { port: 6443 }] } # Kubernetes")
    if source in [*USE_FILES, "postgres"]:
        rules.append(f"    - {{ to: [{{ ipBlock: {{ cidr: {AWS_LOGIN} }} }}], ports: [{{ port: 80 }}] }} # rights in AWS")
    if source in INTERNET:
        rules += ["    - to: [{ ipBlock: { cidr: 0.0.0.0/0, except: [10.0.0.0/8, 172.16.0.0/12, 192.168.0.0/16] } }]",
                  f"      ports: {ports(INTERNET[source])}"]
    return rules


def network_rule(name):
    _, labels, _ = PODS[name]
    lines = ["---", "apiVersion: networking.k8s.io/v1", "kind: NetworkPolicy", f"metadata: {{ name: {name} }}", "spec:",
             f"  podSelector: {{ matchLabels: {yaml_map(labels)} }}"]
    incoming = ingress(name) if name in CALLS else []
    outgoing = egress(name)
    if incoming:
        lines += ["  ingress:", *incoming]
    if outgoing:
        lines += ["  egress:", *outgoing]
    kinds = [kind for kind, rules in (("Ingress", incoming), ("Egress", outgoing)) if rules]
    return [*lines, f"  policyTypes: [{', '.join(kinds)}]"] if kinds else []


def mesh_rule(target):
    _, labels, _ = PODS[target]
    lines = ["---", "apiVersion: security.istio.io/v1", "kind: AuthorizationPolicy", f"metadata: {{ name: {target} }}",
             "spec:", f"  selector: {{ matchLabels: {yaml_map(labels)} }}", "  action: ALLOW", "  rules:"]
    for port, names in CALLS[target].items():
        accounts = dict.fromkeys(f"cluster.local/ns/{PODS[name][0]}/sa/{PODS[name][2]}" for name in names)
        lines += ["    - from:", "        - source:", "            principals:",
                  *(f"              - {account}" for account in accounts),
                  f'      to: [{{ operation: {{ ports: ["{port}"] }} }}]']
    return lines


HEAD = """\
# Written by access.py. Change it there
#
# Nothing may talk to anything, except for what follows. DNS is open to all
apiVersion: networking.k8s.io/v1
kind: NetworkPolicy
metadata: { name: default-deny }
spec:
  podSelector: {}
  policyTypes: [Ingress, Egress]
  egress:
    - to: [{ namespaceSelector: { matchLabels: { kubernetes.io/metadata.name: kube-system } }, podSelector: { matchLabels: { k8s-app: kube-dns } } }]
      ports: [{ port: 53, protocol: UDP }, { port: 53, protocol: TCP }]
---
apiVersion: security.istio.io/v1
kind: AuthorizationPolicy
metadata: { name: default-deny }
spec: {}
---
# Traffic that is not encrypted is refused
apiVersion: security.istio.io/v1
kind: PeerAuthentication
metadata: { name: default }
spec: { mtls: { mode: STRICT } }"""


def write():
    ours = [name for name, (namespace, _, _) in PODS.items() if namespace == "finops"]
    lines = [HEAD]
    for name in ours:
        lines += network_rule(name)
    for name in ours:
        if name in CALLS:
            lines += mesh_rule(name)
    (HERE / "access.yaml").write_text("\n".join(lines) + "\n")


if __name__ == "__main__":
    write()
