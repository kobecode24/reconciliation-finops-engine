"""Checks the token like the Java services do: signature, issuer, expiry, role and organization."""
from __future__ import annotations

import re
from dataclasses import dataclass
from typing import Any

import jwt
from fastapi import Depends, HTTPException
from fastapi.security import HTTPAuthorizationCredentials, HTTPBearer

from src import config

_ALLOWED_ROLES = {"finops-maker", "finops-analyst", "finops-admin"}
_TENANT = re.compile(r"[a-z0-9][a-z0-9-]{0,62}")
_keys = jwt.PyJWKClient(config.JWKS_URL, cache_keys=True, lifespan=300)


@dataclass(frozen=True)
class User:
    id: str
    tenant: str


def signing_key(token: str) -> Any:
    return _keys.get_signing_key_from_jwt(token).key


def current_user(credentials: HTTPAuthorizationCredentials = Depends(HTTPBearer())) -> User:
    token = credentials.credentials
    try:
        claims = jwt.decode(token, signing_key(token), algorithms=["RS256"], issuer=config.ISSUER,
                            options={"verify_aud": False, "require": ["exp", "iss", "sub"]})
    except jwt.PyJWTError as error:
        raise HTTPException(401, "Token rejected", {"WWW-Authenticate": "Bearer"}) from error
    if not _ALLOWED_ROLES & set(claims.get("realm_access", {}).get("roles", [])):
        raise HTTPException(403, "Only makers, analysts and admins may create test data")
    organizations = list(claims.get("organization") or [])
    if len(organizations) != 1 or not _TENANT.fullmatch(organizations[0]):
        raise HTTPException(403, "The token does not name one organization")
    return User(claims["sub"], organizations[0])
