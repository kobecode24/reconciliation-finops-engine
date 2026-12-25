# The public gateway asks this about every call to /api, see k8s/platform/opa.yaml. The rights are in
# rights.yaml. The services check the same rights once more, but there a change needs a release.
package finops.authz

import rego.v1

call := input.attributes.request.http

path := split(call.path, "?")[0]

# The first line that fits
right := [line |
	some line in data.rights
	call.method in line.methods
	glob.match(line.path, ["/"], path)
][0]

allow if "everybody" in right.roles

allow if {
	some role in enough
	concat("-", ["finops", role]) in claims.realm_access.roles
}

# An admin has all the roles of an organization. The operator sees all organizations together, so that is no right of an admin
enough := right.roles if "operator" in right.roles

else := array.concat(["admin"], right.roles)

decision := {"allowed": true} if allow

else := refused(503, "The login service does not answer. Try again in a moment") if keycloak_is_away

else := refused(403, "Your role does not allow this") if claims

else := refused(401, "Please sign in")

refused(status, title) := {
	"allowed": false,
	"http_status": status,
	"headers": {"content-type": "application/problem+json"},
	"body": json.marshal({"status": status, "title": title}),
}

token := substring(call.headers.authorization, 7, -1) if startswith(call.headers.authorization, "Bearer ")

# Only a token that our Keycloak signed and that has not expired
claims := payload if {
	[valid, _, payload] := io.jwt.decode_verify(token, {"cert": keys, "iss": opa.runtime().env.KEYCLOAK_ISSUER_URI})
	valid
}

key_id := io.jwt.decode(token)[0].kid

# The public keys are kept for an hour. A key that is not among them can be new, so they are fetched again, but only
# once a minute: anybody can invent names of keys, and each one would cost a call to Keycloak and memory
keys := kept if {
	kept := fetch("", 3600)
	key_id in [key.kid | some key in json.unmarshal(kept).keys]
} else := fetch("?new", 60) if key_id

fetch(query, seconds) := answer.raw_body if {
	answer := http.send({
		"method": "GET",
		"url": concat("", [opa.runtime().env.KEYCLOAK_JWKS_URI, query]),
		"timeout": "1500ms", # less than the entry waits for us
		"raise_error": false,
		"force_cache": true,
		"force_cache_duration_seconds": seconds,
	})
	answer.status_code == 200
}

# There is a token, but nobody can tell whether it is good
keycloak_is_away if {
	key_id
	not keys
}
