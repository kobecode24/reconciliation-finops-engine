"""Writes the Keycloak realm of the demo: the one of the project with another address and other passwords."""
import json
import os

ORIGIN = os.environ["ORIGIN"]
GUEST = os.getenv("GUEST")  # set on a server only


def password(name: str) -> str:
    return os.getenv(name.upper().replace("-", "_") + "_PASSWORD") or f"{name}123"


with open("/demo/realm-export.json") as file:
    realm = json.load(file)

clients = {client["clientId"]: client for client in realm["clients"]}
dashboard = clients["finops-dashboard"]
dashboard.update(redirectUris=[f"{ORIGIN}/*"], webOrigins=[ORIGIN], directAccessGrantsEnabled=False)
# load.py signs in with this client, because a script cannot fill in the login page
realm["clients"].append({
    "clientId": "demo-loader", "name": "Loads the sample data", "enabled": True, "protocol": "openid-connect",
    "publicClient": False, "secret": os.environ["LOADER_SECRET"], "standardFlowEnabled": False,
    "directAccessGrantsEnabled": True, "defaultClientScopes": dashboard["defaultClientScopes"],
})
people = {user["username"]: user for user in realm["users"]}
people["maker"]["firstName"], people["checker"]["firstName"] = "Mia", "Chris"
for name, user in people.items():
    if "credentials" in user:
        user["credentials"][0]["value"] = password(name)

if GUEST:
    unused = {"analyst", "auditor", "operator"}  # they would keep the passwords everybody knows
    realm["users"] = [user for user in realm["users"] if user["username"] not in unused]
    realm["users"].append({
        "username": GUEST, "email": f"{GUEST}@finops.local", "emailVerified": True, "enabled": True,
        "firstName": "Guest", "lastName": "Visitor", "realmRoles": ["finops-auditor"],
        "credentials": [{"type": "password", "value": GUEST, "temporary": False}],
    })
    acme = next(org for org in realm["organizations"] if org["alias"] == "acme")
    acme["members"] = [member for member in acme["members"] if member["username"] not in unused]
    acme["members"].append({"username": GUEST, "membershipType": "UNMANAGED"})
    # Anybody could lock the guest out with five wrong passwords. The other passwords are random and
    # long, so guessing them is hopeless without a lock too
    realm["bruteForceProtected"] = False
    realm["resetPasswordAllowed"] = False
    # Everybody shares the guest: nobody may give it another password or a second factor
    realm["requiredActions"] = [
        {"alias": alias, "name": alias, "providerId": alias, "enabled": False, "defaultAction": False, "priority": 10}
        for alias in ("UPDATE_PASSWORD", "UPDATE_PROFILE", "UPDATE_EMAIL", "VERIFY_EMAIL", "VERIFY_PROFILE",
                      "CONFIGURE_TOTP", "CONFIGURE_RECOVERY_AUTHN_CODES", "webauthn-register",
                      "webauthn-register-passwordless", "delete_account", "delete_credential", "idp_link")]

with open("/realm/realm.json", "w") as file:
    json.dump(realm, file, indent=1)
print(f"Realm for {ORIGIN} with {len(realm['users'])} users")
