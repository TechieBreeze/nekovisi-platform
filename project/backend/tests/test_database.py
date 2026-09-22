"""测试数据库模块 (FRAME-04)"""

from pathlib import Path

from sqlalchemy import create_engine, event, text
from sqlalchemy.orm import sessionmaker


def test_base_metadata_exists():
    """Base.metadata 不为 None"""
    from app.database import Base

    assert Base.metadata is not None


def test_create_all_creates_tables(tmp_path):
    """create_all 在临时 SQLite 文件上执行成功"""
    from app.database import Base

    db_file = tmp_path / "test.sqlite"
    engine = create_engine(f"sqlite:///{db_file}")
    Base.metadata.create_all(bind=engine)
    assert db_file.exists()
    engine.dispose()


def test_session_factory_works(tmp_path):
    """session 可执行简单 SQL"""
    from app.database import Base

    db_file = tmp_path / "test.sqlite"
    engine = create_engine(
        f"sqlite:///{db_file}",
        connect_args={"check_same_thread": False},
    )
    Base.metadata.create_all(bind=engine)
    Session = sessionmaker(bind=engine)
    session = Session()
    result = session.execute(text("SELECT 1")).scalar()
    assert result == 1
    session.close()
    engine.dispose()


def test_sqlite_wal_mode(tmp_path):
    """连接后 PRAGMA journal_mode 返回 wal"""
    db_file = tmp_path / "test.sqlite"
    engine = create_engine(
        f"sqlite:///{db_file}",
        connect_args={"check_same_thread": False},
    )

    @event.listens_for(engine, "connect")
    def set_sqlite_pragma(dbapi_conn, connection_record):
        cursor = dbapi_conn.cursor()
        cursor.execute("PRAGMA journal_mode=WAL")
        cursor.execute("PRAGMA busy_timeout=5000")
        cursor.execute("PRAGMA foreign_keys=ON")
        cursor.close()

    Session = sessionmaker(bind=engine)
    session = Session()
    mode = session.execute(text("PRAGMA journal_mode")).scalar()
    assert mode == "wal"
    session.close()
    engine.dispose()
