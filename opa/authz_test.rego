# opa test opa
package finops.authz_test

import data.finops.authz
import rego.v1

ask(method, path) := {"attributes": {"request": {"http": {"method": method, "path": path, "headers": {}}}}}

may(role, method, path) if {
	authz.decision.allowed with input as ask(method, path) with authz.claims as {"realm_access": {"roles": [concat("-", ["finops", role])]}}
}

status(role, method, path) := code if {
	code := authz.decision.http_status with input as ask(method, path) with authz.claims as {"realm_access": {"roles": [role]}}
}

test_a_maker_uploads_and_reconciles if {
	may("maker", "POST", "/api/v1/batches/initiate")
	may("maker", "POST", "/api/v1/batches/42/confirm")
	may("maker", "POST", "/api/v1/runs")
	may("maker", "POST", "/api/v1/accounts")
}

test_a_maker_does_not_decide if {
	not may("maker", "POST", "/api/v1/review/42/approve")
	not may("maker", "POST", "/api/v1/runs/42/sign-off")
	not may("maker", "POST", "/api/v1/breaks/42/close")
}

test_a_checker_decides_but_does_not_upload if {
	may("checker", "POST", "/api/v1/review/42/approve")
	may("checker", "POST", "/api/v1/review/bulk-approve")
	may("checker", "POST", "/api/v1/runs/42/sign-off")
	not may("checker", "POST", "/api/v1/batches/initiate")
	not may("checker", "POST", "/api/v1/runs")
}

test_an_auditor_reads_everything_and_changes_nothing if {
	every path in ["/api/v1/audit?page=0", "/api/v1/audit/verify", "/api/v1/history/42", "/api/v1/runs", "/api/v1/runs/42/report.pdf"] {
		may("auditor", "GET", path)
	}
	every path in ["/api/v1/runs", "/api/v1/batches/initiate", "/api/v1/breaks/42/comments", "/api/v1/rules", "/api/v1/accounts"] {
		not may("auditor", "POST", path)
	}
}

test_the_audit_log_is_only_for_auditors if {
	every role in ["maker", "checker", "analyst"] {
		not may(role, "GET", "/api/v1/audit")
		not may(role, "GET", "/api/v1/history/42")
	}
}

test_only_an_admin_changes_the_rules if {
	may("admin", "POST", "/api/v1/rules")
	not may("maker", "POST", "/api/v1/rules")
	may("maker", "POST", "/api/v1/rules/preview")
	may("admin", "GET", "/api/v1/audit")
}

test_totals_of_all_organizations_are_only_for_the_operator if {
	may("operator", "GET", "/api/v1/platform")
	every role in ["maker", "analyst", "checker", "auditor", "admin"] {
		not may(role, "GET", "/api/v1/platform")
		may(role, "GET", "/api/v1/system")
		may(role, "GET", "/api/v1/runs/42/timeline")
	}
}

test_the_operator_sees_nothing_of_an_organization if {
	every path in ["/api/v1/system", "/api/v1/runs", "/api/v1/runs/42/timeline", "/api/v1/breaks", "/api/v1/audit", "/api/v1/users"] {
		not may("operator", "GET", path)
	}
	not may("operator", "POST", "/api/v1/platform")
}

test_what_is_not_in_the_list_is_refused if {
	not may("admin", "GET", "/api/v1/unknown")
	not may("admin", "DELETE", "/api/v1/runs/42")
	not may("admin", "GET", "/api/v2/runs")
}

test_everybody_may_ask_for_the_health if {
	authz.decision.allowed with input as ask("GET", "/api/v1/health")
}

test_without_a_token_it_is_401_and_without_the_right_403 if {
	authz.decision.http_status == 401 with input as ask("GET", "/api/v1/runs")
	status("offline_access", "GET", "/api/v1/runs") == 403
}

# A real token, signed with a key that is not the one of our Keycloak, one from another address and an expired one
key := {"kty": "oct", "kid": "1", "k": base64url.encode_no_pad("a secret that only this test knows")}

signed(claims) := io.jwt.encode_sign({"alg": "HS256", "typ": "JWT", "kid": "1"}, claims, key)

with_token(claims) := {"attributes": {"request": {"http": {
	"method": "GET", "path": "/api/v1/runs",
	"headers": {"authorization": concat(" ", ["Bearer", signed(claims)])},
}}}}

person := {"iss": "https://login", "exp": 32503680000, "realm_access": {"roles": ["finops-maker"]}}

runtime := {"env": {"KEYCLOAK_ISSUER_URI": "https://login", "KEYCLOAK_JWKS_URI": "http://keys"}}

test_only_valid_tokens_count if {
	kept := {"status_code": 200, "raw_body": json.marshal({"keys": [key]})}
	every claims in [object.union(person, {"iss": "https://elsewhere"}), object.union(person, {"exp": 1})] {
		authz.decision.http_status == 401 with input as with_token(claims) with opa.runtime as runtime with http.send as kept
	}
	other := {"status_code": 200, "raw_body": json.marshal({"keys": [{"kty": "oct", "kid": "1", "k": base64url.encode_no_pad("another secret")}]})}
	authz.decision.http_status == 401 with input as with_token(person) with opa.runtime as runtime with http.send as other
}

test_without_an_answer_of_keycloak_nobody_is_told_to_sign_in if {
	every away in [{"status_code": 0, "error": {"message": "timeout"}}, {"status_code": 503, "raw_body": ""}] {
		authz.decision.http_status == 503 with input as with_token(person) with opa.runtime as runtime with http.send as away
	}

	# What is no token at all does not need Keycloak
	nonsense := object.union(ask("GET", "/api/v1/runs"), {"attributes": {"request": {"http": {"headers": {"authorization": "Bearer nonsense"}}}}})
	authz.decision.http_status == 401 with input as nonsense with opa.runtime as runtime with http.send as {"status_code": 0}
}

# Only two addresses may ever be asked, whatever the token says. Every other one would be kept for an hour
only_known_addresses(request) := {"status_code": 200, "raw_body": json.marshal({"keys": [key]})} if {
	request.url in ["http://keys", "http://keys?new"]
} else := {"status_code": 0}

test_an_invented_key_costs_no_memory if {
	invented := io.jwt.encode_sign({"alg": "HS256", "typ": "JWT", "kid": "invented"}, person, {"kty": "oct", "k": base64url.encode_no_pad("a secret of somebody else")})
	question := object.union(with_token(person), {"attributes": {"request": {"http": {"headers": {"authorization": concat(" ", ["Bearer", invented])}}}}})
	authz.decision.http_status == 401 with input as question with opa.runtime as runtime with http.send as only_known_addresses
}

# The kept keys do not have it yet, the fresh ones do
after_a_change(request) := {"status_code": 200, "raw_body": json.marshal({"keys": [object.union(key, {"kid": "old"})]})} if {
	request.url == "http://keys"
} else := {"status_code": 200, "raw_body": json.marshal({"keys": [key]})}

test_a_new_key_counts if {
	authz.keys == json.marshal({"keys": [key]}) with input as with_token(person) with opa.runtime as runtime with http.send as after_a_change
}
