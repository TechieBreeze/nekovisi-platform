"""测试路径解析模块 (FRAME-03)"""

from pathlib import Path


def test_get_app_root_dev_mode():
    """开发模式下 get_app_root 返回项目根目录（包含 backend/ 子目录）"""
    from app.config import get_app_root

    root = get_app_root()
    assert root.is_dir()
    # 项目根目录应包含 backend/ 子目录
    assert (root / "backend").is_dir()


def test_get_data_dir_creates_directory(tmp_path, monkeypatch):
    """get_data_dir 自动创建 data/ 目录"""
    monkeypatch.setattr("app.config.get_app_root", lambda: tmp_path)
    from app.config import get_data_dir

    data_dir = get_data_dir()
    assert data_dir == tmp_path / "data"
    assert data_dir.is_dir()


def test_get_data_dir_uses_env_override(tmp_path, monkeypatch):
    """CONTESTHELPER_DATA_DIR 应覆盖默认 data/ 路径"""
    custom_data_dir = tmp_path / "custom-data"
    monkeypatch.setenv("CONTESTHELPER_DATA_DIR", str(custom_data_dir))
    monkeypatch.setattr("app.config.get_app_root", lambda: tmp_path / "should-not-be-used")
    from app.config import get_data_dir

    data_dir = get_data_dir()
    assert data_dir == custom_data_dir
    assert data_dir.is_dir()


def test_get_data_dir_falls_back_to_app_root(tmp_path, monkeypatch):
    """未设置环境变量时仍回退到 app_root/data"""
    monkeypatch.delenv("CONTESTHELPER_DATA_DIR", raising=False)
    monkeypatch.setattr("app.config.get_app_root", lambda: tmp_path)
    from app.config import get_data_dir

    data_dir = get_data_dir()
    assert data_dir == tmp_path / "data"
    assert data_dir.is_dir()


def test_get_db_path(tmp_path, monkeypatch):
    """get_db_path 返回 data/db.sqlite 路径"""
    monkeypatch.setattr("app.config.get_app_root", lambda: tmp_path)
    from app.config import get_db_path

    db_path = get_db_path()
    assert db_path == tmp_path / "data" / "db.sqlite"


def test_is_dev_true():
    """开发模式下 IS_DEV 为 True"""
    from app.config import IS_DEV

    assert IS_DEV is True
