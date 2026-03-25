import logging
from sqlalchemy import create_engine, Column, Integer, String, DateTime, text
from sqlalchemy.orm import declarative_base, sessionmaker, Session
from src.config import settings

logger = logging.getLogger(__name__)

Base = declarative_base()

class SyntheticAuditTrail(Base):
    __tablename__ = 'synthetic_audit_trail'
    
    id = Column(Integer, primary_key=True)
    job_id = Column(String(255), unique=True, nullable=False, index=True)
    format_type = Column(String(50), nullable=False)
    row_count = Column(Integer, nullable=False)
    prng_seed = Column(Integer, nullable=False)
    sha256_hash = Column(String(64), nullable=False, index=True)
    minio_object_key = Column(String(1024), nullable=False)
    closing_balance = Column(String(50), nullable=True)
    created_at = Column(DateTime(timezone=True), server_default=text('now()'))

# C4 Fix: Use synchronous engine for Celery prefork workers.
# asyncio.run() inside forked workers is fragile and can deadlock.
# Celery tasks are synchronous by nature — use sync SQLAlchemy.
_sync_dsn = settings.POSTGRES_DSN.replace("+asyncpg", "+psycopg2")

class DatabaseAuditLogger:
    """
    Pillar 5: Maps Alembic Migrations to synchronous Celery-safe CRUD.
    Uses psycopg2 sync driver instead of asyncpg to avoid asyncio.run() inside prefork.
    """
    def __init__(self):
        self.engine = create_engine(_sync_dsn, echo=False, pool_pre_ping=True)
        self.SessionLocal = sessionmaker(bind=self.engine, expire_on_commit=False)

    def log_generation(self, 
                         job_id: str, 
                         format_type: str, 
                         row_count: int, 
                         seed: int, 
                         sha256_hash: str, 
                         minio_url: str,
                         closing_balance: str):
                         
        logger.info(f"Writing Generation Matrix Cryptographic parameters to Postgres [Job: {job_id}]")
        
        with self.SessionLocal() as session:
            record = SyntheticAuditTrail(
                job_id=job_id,
                format_type=format_type,
                row_count=row_count,
                prng_seed=seed,
                sha256_hash=sha256_hash,
                minio_object_key=minio_url,
                closing_balance=closing_balance
            )
            session.add(record)
            session.commit()

    def get_job_by_id(self, job_id: str) -> dict | None:
        """H7 Fix: Query audit trail for deterministic replay parameters."""
        with self.SessionLocal() as session:
            row = session.query(SyntheticAuditTrail).filter_by(job_id=job_id).first()
            if not row:
                return None
            return {
                "job_id": row.job_id,
                "format_type": row.format_type,
                "row_count": row.row_count,
                "prng_seed": row.prng_seed,
                "sha256_hash": row.sha256_hash,
                "minio_object_key": row.minio_object_key,
                "closing_balance": row.closing_balance,
            }
