"""add_closing_balance_column

Revision ID: 002_add_closing_balance
Revises: 001_initial
Create Date: 2026-03-25 12:00:00.000000

Fix: Made idempotent using PostgreSQL native IF NOT EXISTS syntax.
     Original op.add_column() threw DuplicateColumnError when the column
     already existed, aborting the entire transaction and permanently
     desyncing alembic_version from the actual schema.
"""
from typing import Sequence, Union

from alembic import op
import sqlalchemy as sa

revision: str = '002_add_closing_balance'
down_revision: Union[str, None] = '001_initial'
branch_labels: Union[str, Sequence[str], None] = None
depends_on: Union[str, Sequence[str], None] = None


def upgrade() -> None:
    # PostgreSQL 9.6+ native IF NOT EXISTS — never triggers a transaction abort.
    # Using raw SQL instead of op.add_column() to avoid DuplicateColumnError
    # which causes PostgreSQL to mark the entire transaction as ABORTED.
    # Once aborted, all subsequent SQL (including alembic_version INSERT) fails
    # with InFailedSqlTransaction, permanently desyncing the migration state.
    op.execute(
        "ALTER TABLE synthetic_audit_trail "
        "ADD COLUMN IF NOT EXISTS closing_balance VARCHAR(50)"
    )


def downgrade() -> None:
    op.execute(
        "ALTER TABLE synthetic_audit_trail "
        "DROP COLUMN IF EXISTS closing_balance"
    )
