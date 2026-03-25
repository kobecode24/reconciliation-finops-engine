"""add_closing_balance_column

Revision ID: 002_add_closing_balance
Revises: 001_initial
Create Date: 2026-03-25 12:00:00.000000

"""
from typing import Sequence, Union

from alembic import op
import sqlalchemy as sa

revision: str = '002_add_closing_balance'
down_revision: Union[str, None] = '001_initial'
branch_labels: Union[str, Sequence[str], None] = None
depends_on: Union[str, Sequence[str], None] = None

def upgrade() -> None:
    op.add_column('synthetic_audit_trail',
        sa.Column('closing_balance', sa.String(length=50), nullable=True)
    )

def downgrade() -> None:
    op.drop_column('synthetic_audit_trail', 'closing_balance')
