"""006 add medal_config to contests

Revision ID: 006
Revises: 005
Create Date: 2025-07-25

"""

from typing import Sequence, Union

from alembic import op
import sqlalchemy as sa

# revision identifiers, used by Alembic.
revision: str = "006"
down_revision: Union[str, None] = "005"
branch_labels: Union[str, Sequence[str], None] = None
depends_on: Union[str, Sequence[str], None] = None


def upgrade() -> None:
    op.add_column("contests", sa.Column("medal_config", sa.JSON(), nullable=True))


def downgrade() -> None:
    op.drop_column("contests", "medal_config")
