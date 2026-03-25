import logging
from fastapi import FastAPI, Depends, HTTPException, status
from fastapi.security import HTTPBearer, HTTPAuthorizationCredentials
from jose import jwt, jwk, JWTError
from jose.utils import base64url_decode
import requests

from opentelemetry.instrumentation.fastapi import FastAPIInstrumentor
from src.config import settings
import src.celery_app  # Initialize the global Redis Broker explicitly

# Initialize OTel and FastApi
logging.basicConfig(level=logging.INFO)
logger = logging.getLogger(__name__)

app = FastAPI(
    title="Data Synthesis API",
    description="Deterministic File Generation mapped to Local FinOps Ecosystems",
    version="1.0.0"
)

# Keycloak Security Configuration
security = HTTPBearer()

# M17 Fix: Cache Keycloak public keys with TTL (5 minutes)
import time
_cached_keys: list = []
_cached_at: float = 0.0
_KEYCLOAK_CACHE_TTL = 300  # 5 minutes

def fetch_public_keys():
    global _cached_keys, _cached_at
    now = time.monotonic()
    if _cached_keys and (now - _cached_at) < _KEYCLOAK_CACHE_TTL:
        return _cached_keys
    try:
        response = requests.get(settings.KEYCLOAK_CERTS_URL, timeout=5)
        response.raise_for_status()
        keys = response.json().get('keys', [])
        _cached_keys = keys
        _cached_at = now
        return keys
    except Exception as e:
        logger.error(f"Failed to fetch Keycloak certs: {e}")
        return _cached_keys  # Return stale keys as fallback

def verify_jwt(credentials: HTTPAuthorizationCredentials = Depends(security)):
    token = credentials.credentials
    try:
        # Get unverified header
        unverified_header = jwt.get_unverified_header(token)
        kid = unverified_header.get('kid')
        if not kid:
            raise HTTPException(status_code=401, detail="Invalid token header. No kid.")
        
        keys = fetch_public_keys()
        rsa_key = {}
        for key in keys:
            if key['kid'] == kid:
                rsa_key = {
                    'kty': key['kty'],
                    'kid': key['kid'],
                    'use': key['use'],
                    'n': key['n'],
                    'e': key['e']
                }
                break

        if not rsa_key:
            raise HTTPException(status_code=401, detail="Public key not found.")
            
        # Verify Token Signature
        payload = jwt.decode(
            token,
            rsa_key,
            algorithms=["RS256"],
            audience="finops-api",  # C5 Fix: enforce Keycloak client audience
            options={"verify_aud": True} 
        )
        return payload
    except JWTError as e:
        logger.error(f"JWT Verification Failed: {e}")
        raise HTTPException(
            status_code=status.HTTP_401_UNAUTHORIZED,
            detail="Could not validate credentials",
            headers={"WWW-Authenticate": "Bearer"},
        )

# Instrument the entrypoint Native
FastAPIInstrumentor.instrument_app(app)

@app.get("/health")
async def health_check():
    return {"status": "ok", "environment": "local-only"}

# Mount the Phase 2 Synthetic and Extraction Routes
from src.api.v1 import synthesis_router, extraction_router

app.include_router(synthesis_router.router)
app.include_router(extraction_router.router)
