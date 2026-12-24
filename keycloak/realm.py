"""Writes the realm for the Keycloak operator from realm-export.json: python3 keycloak/realm.py

The people with simple passwords exist only in the cluster on your own machine. The operator creates
a realm that is missing. It does not change one that is there: do that in the admin console.
"""
import json
from pathlib import Path

root = Path(__file__).resolve().parent.parent


def write(overlay, realm):
    resource = {
        "apiVersion": "k8s.keycloak.org/v2beta1",
        "kind": "KeycloakRealmImport",
        "metadata": {"name": "finops", "annotations": {"argocd.argoproj.io/sync-wave": "1"}},
        "spec": {
            "keycloakCRName": "keycloak",
            "placeholders": {"KEYCLOAK_AUDIT_CLIENT_SECRET": {"secret": {"name": "keycloak-audit-client", "key": "password"}}},
            "resources": {"requests": {"cpu": "200m", "memory": "640Mi"}, "limits": {"memory": "1Gi"}},
            "realm": realm,
        },
    }
    path = root / "k8s/overlays" / overlay / "finops/realm.json"
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(resource, indent=2, ensure_ascii=False) + "\n")


realm = json.loads((root / "keycloak/realm-export.json").read_text())
write("local", realm)
no_people = [user for user in realm["users"] if user["username"].startswith("service-account-")]
organizations = [{**org, "members": []} for org in realm.get("organizations", [])]
# On the internet only the page of Keycloak asks for passwords, and it leads back to our own address only
clients = [{**client, "directAccessGrantsEnabled": False,
            **{key: [address for address in client[key] if not address.startswith("http://localhost")]
               for key in ("redirectUris", "webOrigins") if key in client}} for client in realm["clients"]]
write("aws", {**realm, "clients": clients, "users": no_people, "organizations": organizations})
