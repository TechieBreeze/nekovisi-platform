"""005 contest tables (rooms, seats, contests, and related)

Revision ID: 005
Revises: 004
Create Date: 2025-07-23

"""

from typing import Sequence, Union

from alembic import op
import sqlalchemy as sa

# revision identifiers, used by Alembic.
revision: str = "005"
down_revision: Union[str, None] = "004"
branch_labels: Union[str, Sequence[str], None] = None
depends_on: Union[str, Sequence[str], None] = None


def upgrade() -> None:
    # 1. rooms
    op.create_table(
        "rooms",
        sa.Column("id", sa.Integer(), primary_key=True, autoincrement=True),
        sa.Column("name", sa.String(100), nullable=False, unique=True),
        sa.Column("created_at", sa.DateTime(), nullable=False),
        sa.Column("updated_at", sa.DateTime(), nullable=False),
    )

    # 2. seats (FK → rooms)
    op.create_table(
        "seats",
        sa.Column("id", sa.Integer(), primary_key=True, autoincrement=True),
        sa.Column(
            "room_id",
            sa.Integer(),
            sa.ForeignKey("rooms.id", ondelete="CASCADE"),
            nullable=False,
        ),
        sa.Column("label", sa.String(50), nullable=False),
        sa.Column("sort_order", sa.Integer(), nullable=False, server_default="0"),
        sa.Column("created_at", sa.DateTime(), nullable=False),
        sa.UniqueConstraint("room_id", "label", name="uq_room_seat_label"),
    )

    # 3. contests (FK → registration_forms, oj_configs)
    op.create_table(
        "contests",
        sa.Column("id", sa.Integer(), primary_key=True, autoincrement=True),
        sa.Column("name", sa.String(200), nullable=False),
        sa.Column("prefix", sa.String(50), nullable=False),
        sa.Column("status", sa.String(20), nullable=False, server_default="preparing"),
        sa.Column(
            "form_id",
            sa.Integer(),
            sa.ForeignKey("registration_forms.id", ondelete="CASCADE"),
            nullable=False,
        ),
        sa.Column(
            "oj_config_id",
            sa.Integer(),
            sa.ForeignKey("oj_configs.id", ondelete="SET NULL"),
            nullable=True,
        ),
        sa.Column("password_length", sa.Integer(), nullable=False, server_default="10"),
        sa.Column("export_fields", sa.JSON(), nullable=False, server_default="[]"),
        sa.Column("created_at", sa.DateTime(), nullable=False),
        sa.Column("updated_at", sa.DateTime(), nullable=False),
    )

    # 4. contest_rooms (FK → contests, rooms)
    op.create_table(
        "contest_rooms",
        sa.Column("id", sa.Integer(), primary_key=True, autoincrement=True),
        sa.Column(
            "contest_id",
            sa.Integer(),
            sa.ForeignKey("contests.id", ondelete="CASCADE"),
            nullable=False,
        ),
        sa.Column(
            "room_id",
            sa.Integer(),
            sa.ForeignKey("rooms.id", ondelete="CASCADE"),
            nullable=False,
        ),
        sa.UniqueConstraint("contest_id", "room_id", name="uq_contest_room"),
    )

    # 5. group_room_mappings (FK → contests, rooms)
    op.create_table(
        "group_room_mappings",
        sa.Column("id", sa.Integer(), primary_key=True, autoincrement=True),
        sa.Column(
            "contest_id",
            sa.Integer(),
            sa.ForeignKey("contests.id", ondelete="CASCADE"),
            nullable=False,
        ),
        sa.Column("group_name", sa.String(100), nullable=False),
        sa.Column(
            "room_id",
            sa.Integer(),
            sa.ForeignKey("rooms.id", ondelete="CASCADE"),
            nullable=False,
        ),
        sa.UniqueConstraint(
            "contest_id", "group_name", "room_id", name="uq_contest_group_room"
        ),
    )

    # 6. seat_assignments (FK → contests, registrations, seats)
    op.create_table(
        "seat_assignments",
        sa.Column("id", sa.Integer(), primary_key=True, autoincrement=True),
        sa.Column(
            "contest_id",
            sa.Integer(),
            sa.ForeignKey("contests.id", ondelete="CASCADE"),
            nullable=False,
        ),
        sa.Column(
            "registration_id",
            sa.Integer(),
            sa.ForeignKey("registrations.id", ondelete="SET NULL"),
            nullable=True,
        ),
        sa.Column(
            "seat_id",
            sa.Integer(),
            sa.ForeignKey("seats.id", ondelete="SET NULL"),
            nullable=True,
        ),
        sa.Column("created_at", sa.DateTime(), nullable=False),
        sa.UniqueConstraint(
            "contest_id", "registration_id", name="uq_contest_registration"
        ),
        sa.UniqueConstraint("contest_id", "seat_id", name="uq_contest_seat"),
    )

    # 7. contest_accounts (FK → contests, registrations, seat_assignments)
    op.create_table(
        "contest_accounts",
        sa.Column("id", sa.Integer(), primary_key=True, autoincrement=True),
        sa.Column(
            "contest_id",
            sa.Integer(),
            sa.ForeignKey("contests.id", ondelete="CASCADE"),
            nullable=False,
        ),
        sa.Column(
            "registration_id",
            sa.Integer(),
            sa.ForeignKey("registrations.id", ondelete="SET NULL"),
            nullable=True,
        ),
        sa.Column(
            "seat_assignment_id",
            sa.Integer(),
            sa.ForeignKey("seat_assignments.id", ondelete="SET NULL"),
            nullable=True,
        ),
        sa.Column("username", sa.String(100), nullable=False),
        sa.Column("password", sa.String(100), nullable=False),
        sa.Column("display_name", sa.String(200), nullable=False, server_default=""),
        sa.Column("push_status", sa.String(20), nullable=False, server_default="pending"),
        sa.Column("push_error", sa.String(500), nullable=True),
        sa.Column("pushed_at", sa.DateTime(), nullable=True),
        sa.Column("created_at", sa.DateTime(), nullable=False),
        sa.UniqueConstraint("contest_id", "username", name="uq_contest_username"),
    )

    # 8. contest_oj_entities (FK → contests)
    op.create_table(
        "contest_oj_entities",
        sa.Column("id", sa.Integer(), primary_key=True, autoincrement=True),
        sa.Column(
            "contest_id",
            sa.Integer(),
            sa.ForeignKey("contests.id", ondelete="CASCADE"),
            nullable=False,
        ),
        sa.Column("entity_type", sa.String(20), nullable=False),
        sa.Column("entity_id", sa.String(100), nullable=False),
        sa.Column("entity_name", sa.String(200), nullable=False, server_default=""),
        sa.Column("created_at", sa.DateTime(), nullable=False),
    )


def downgrade() -> None:
    op.drop_table("contest_oj_entities")
    op.drop_table("contest_accounts")
    op.drop_table("seat_assignments")
    op.drop_table("group_room_mappings")
    op.drop_table("contest_rooms")
    op.drop_table("contests")
    op.drop_table("seats")
    op.drop_table("rooms")
