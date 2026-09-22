"""OJ 榜单适配器工厂 — 根据 oj_type 返回对应适配器实例"""

from app.services.oj_scoreboard_base import OjScoreboardAdapter
from app.services.oj_scoreboard_domjudge import DomjudgeScoreboardAdapter

# 适配器注册表：oj_type -> adapter class
_ADAPTERS: dict[str, type[OjScoreboardAdapter]] = {
    "domjudge": DomjudgeScoreboardAdapter,
}


def get_scoreboard_adapter(oj_type: str) -> OjScoreboardAdapter:
    """
    根据 OJ 类型获取对应的榜单适配器。

    Args:
        oj_type: OJ 类型标识（如 "domjudge", "hoj"）

    Raises:
        ValueError: 不支持的 OJ 类型

    Usage:
        添加新 OJ 支持时，只需：
        1. 创建 oj_scoreboard_xxx.py 实现 OjScoreboardAdapter
        2. 在本文件 _ADAPTERS 中注册
    """
    adapter_cls = _ADAPTERS.get(oj_type)
    if not adapter_cls:
        supported = ", ".join(_ADAPTERS.keys())
        raise ValueError(f"不支持的 OJ 类型: {oj_type}（支持: {supported}）")
    return adapter_cls()


def register_adapter(oj_type: str, adapter_cls: type[OjScoreboardAdapter]) -> None:
    """动态注册新的适配器（插件化扩展用）"""
    _ADAPTERS[oj_type] = adapter_cls
