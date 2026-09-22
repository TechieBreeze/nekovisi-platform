"""DOMjudge 比赛创建与管理服务

⚠️ OJ 适配器重构待办：
本模块是 DOMjudge 专属实现，未来应重命名为 oj_contest_domjudge.py
并实现 OjContestAdapter 接口。
重构计划见 docs/oj-adapter-guide.md 第 5 节。

主要功能：
- create_or_update_domjudge_contest() → adapter.create_contest() / update_contest()
- build_contest_json()                → 转换为 DOMjudge 特定的请求格式
- Web 表单操作（API 不支持 PUT）     → DOMjudge 专属，HOJ 不需要
"""

import io
import json
from datetime import datetime, timezone

import httpx

from app.models.account import OjConfig
from app.models.contest import Contest


def _format_time_for_dj(iso_str: str | None) -> str | None:
    """将 ISO 时间字符串转为 DOMjudge 接受的格式（YYYY-MM-DDTHH:MM:SS+00:00）"""
    if not iso_str:
        return None
    try:
        dt = datetime.fromisoformat(iso_str.replace("Z", "+00:00"))
        # 输出带冒号的时区格式
        formatted = dt.strftime("%Y-%m-%dT%H:%M:%S")
        offset = dt.strftime("%z")  # +0000
        # 插入冒号: +0000 -> +00:00
        if offset:
            formatted += f"{offset[:3]}:{offset[3:]}"
        return formatted
    except (ValueError, TypeError):
        return iso_str


def _format_time_for_web(iso_str: str | None) -> str | None:
    """将 ISO 时间字符串转为 DOMjudge Web 编辑页面接受的格式（YYYY-MM-DD HH:MM:SS Asia/Shanghai）"""
    if not iso_str:
        return None
    try:
        dt = datetime.fromisoformat(iso_str.replace("Z", "+00:00"))
        # DOMjudge Web 表单格式: "2026-06-13 13:14:00 Asia/Shanghai"
        return dt.strftime("%Y-%m-%d %H:%M:%S") + " Asia/Shanghai"
    except (ValueError, TypeError):
        return iso_str


def create_or_update_domjudge_contest(oj_config: OjConfig, contest_data: dict) -> dict:
    """创建或更新 DOMjudge 比赛。

    - 不存在：通过 POST /api/contests 创建
    - 已存在：通过 Web 编辑页面更新时间等配置（API 不支持 PUT）

    Returns: {"ok": True, "contest_id": str} or {"ok": False, "error": str}
    """
    base_url = oj_config.base_url.rstrip("/")
    auth = (oj_config.username, oj_config.password)
    contest_id = contest_data.get("id", "")

    try:
        json_content = json.dumps(contest_data).encode("utf-8")
        with httpx.Client(timeout=30) as client:
            # 先检查比赛是否已存在
            if contest_id:
                check_resp = client.get(f"{base_url}/api/contests/{contest_id}", auth=auth)
                if check_resp.status_code == 200:
                    # 已存在，通过 Web 更新时间配置
                    cid = check_resp.json().get("cid")
                    if cid:
                        _update_contest_times_via_web(oj_config, cid, contest_data)
                    return {"ok": True, "contest_id": contest_id}

            # 不存在，创建新的
            resp = client.post(
                f"{base_url}/api/contests",
                files={
                    "json": ("contest.json", io.BytesIO(json_content), "application/json")
                },
                auth=auth,
            )
            if resp.status_code in (200, 201):
                return {"ok": True, "contest_id": resp.text.strip().strip('"')}
            else:
                return {"ok": False, "error": f"HTTP {resp.status_code}: {resp.text[:200]}"}
    except Exception as e:
        return {"ok": False, "error": str(e)}


def _update_contest_times_via_web(oj_config: OjConfig, cid: int, contest_data: dict):
    """通过 Web 编辑页面更新比赛的时间配置"""
    from app.services.domjudge_web import DomjudgeWebClient

    # 构建需要更新的字段
    settings: dict = {}

    start_time = contest_data.get("start_time")
    if start_time:
        settings["starttimeString"] = _format_time_for_web(start_time)

    duration = contest_data.get("duration")
    if duration:
        # duration 格式: "5:00:00" → Web 表单格式: "+5:00:00"
        settings["endtimeString"] = f"+{duration}" if not duration.startswith("+") else duration

    freeze = contest_data.get("scoreboard_freeze_duration")
    if freeze:
        # freeze 相对于结束时间的偏移，Web 表单格式: "+4:00:00"（从开始算的 freeze 时间点）
        settings["freezetimeString"] = f"+{freeze}" if not freeze.startswith("+") else freeze

    name = contest_data.get("name")
    if name:
        settings["name"] = name

    if not settings:
        return

    from app.services.domjudge_web import get_web_client
    wc = get_web_client(oj_config.id, oj_config.base_url, oj_config.username, oj_config.password)
    wc.update_contest_settings(cid, settings)


def build_contest_json(contest: Contest, contest_type: str = "contest") -> dict:
    """构建 DOMjudge contest.json 数据

    contest_type: "contest" 正赛, "warmup" 热身赛
    """
    if contest_type == "warmup":
        data = {
            "id": f"{contest.prefix}-warmup",
            "name": f"{contest.name} - 热身赛",
            "start_time": _format_time_for_dj(contest.warmup_start_time),
            "duration": contest.warmup_duration or "2:00:00",
            "public": contest.is_public,
            "penalty_time": contest.penalty_time,
            "process_balloons": False,
            "medals": {"enabled": False},
        }
    else:
        data = {
            "id": contest.prefix,
            "name": contest.name,
            "start_time": _format_time_for_dj(contest.start_time),
            "duration": contest.duration or "5:00:00",
            "penalty_time": contest.penalty_time,
            "public": contest.is_public,
            "process_balloons": True,
            "medals": {"enabled": False},
        }
        if contest.freeze_duration:
            data["scoreboard_freeze_duration"] = contest.freeze_duration

    # 移除 None 值
    return {k: v for k, v in data.items() if v is not None}


def get_domjudge_contests(oj_config: OjConfig) -> list:
    """获取 DOMjudge 上的比赛列表"""
    try:
        with httpx.Client(timeout=30) as client:
            resp = client.get(
                f"{oj_config.base_url.rstrip('/')}/api/contests",
                auth=(oj_config.username, oj_config.password),
            )
            if resp.status_code == 200:
                return resp.json()
            return []
    except Exception:
        return []
