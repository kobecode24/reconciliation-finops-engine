import logging
from sqlalchemy.ext.asyncio import create_async_engine, AsyncSession
from sqlalchemy.orm import declarative_base, sessionmaker
from sqlalchemy import Column, Integer, String, DateTime, text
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

class DatabaseAuditLogger:
    """
    Pillar 5: Maps Alembic Migrations to pure asyncpg CRUD
    Used inside the Celery Worker task loop
    """
    def __init__(self):
        self.engine = create_async_engine(settings.POSTGRES_DSN, echo=False)
        self.SessionLocal = sessionmaker(
            self.engine, class_=AsyncSession, expire_on_commit=False
        )

    async def log_generation(self, 
                             job_id: str, 
                             format_type: str, 
                             row_count: int, 
                             seed: int, 
                             sha256_hash: str, 
                             minio_url: str,
                             closing_balance: str):
                             
        logger.info(f"Writing Generation Matrix Cryptographic parameters to Postgres [Job: {job_id}]")
        
        async with self.SessionLocal() as session:
            async with session.begin():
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
            # Extends commit automatically natively
