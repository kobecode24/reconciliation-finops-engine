"""initial_synthetic_audit_trail

Revision ID: 001_initial
Revises: 
Create Date: 2026-03-23 23:00:00.000000

"""
from typing import Sequence, Union

from alembic import op
import sqlalchemy as sa

revision: str = '001_initial'
down_revision: Union[str, None] = None
branch_labels: Union[str, Sequence[str], None] = None
depends_on: Union[str, Sequence[str], None] = None

def upgrade() -> None:
    op.create_table('synthetic_audit_trail',
        sa.Column('id', sa.Integer(), nullable=False),
        sa.Column('job_id', sa.String(length=255), nullable=False),
        sa.Column('format_type', sa.String(length=50), nullable=False),
        sa.Column('row_count', sa.Integer(), nullable=False),
        sa.Column('prng_seed', sa.Integer(), nullable=False),
        sa.Column('sha256_hash', sa.String(length=64), nullable=False),
        sa.Column('minio_object_key', sa.String(length=1024), nullable=False),
        sa.Column('created_at', sa.DateTime(timezone=True), server_default=sa.text('now()'), nullable=True),
        sa.PrimaryKeyConstraint('id'),
        sa.UniqueConstraint('job_id')
    )
    # Important: The downstream Java SQL constraint tests identical sha256_hash.
    op.create_index(op.f('ix_synthetic_audit_trail_sha256_hash'), 'synthetic_audit_trail', ['sha256_hash'], unique=False)
    op.create_index(op.f('ix_synthetic_audit_trail_job_id'), 'synthetic_audit_trail', ['job_id'], unique=True)

def downgrade() -> None:
    op.drop_index(op.f('ix_synthetic_audit_trail_job_id'), table_name='synthetic_audit_trail')
    op.drop_index(op.f('ix_synthetic_audit_trail_sha256_hash'), table_name='synthetic_audit_trail')
    op.drop_table('synthetic_audit_trail')
