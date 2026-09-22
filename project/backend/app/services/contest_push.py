"""比赛 DOMjudge 推送服务 — 完整增删改同步 + 归档清理

⚠️ OJ 适配器重构待办：
本模块当前直接调用 DOMjudge API，未来需要重构为适配器模式。
重构计划见 docs/oj-adapter-guide.md 第 4 节。

重构时应将以下逻辑提取到 oj_push_domjudge.py：
- _dj_post()                → adapter.post()
- _fetch_id_maps()          → adapter.list_teams() / list_users()
- _batch_delete()           → adapter.delete_team() / delete_user()
- organization CRUD         → adapter.create_organization()
- group CRUD                → adapter.create_group()
- team+user 创建            → adapter.create_team() / create_user()

保留在本文件的 OJ 无关逻辑：
- _compute_expected_orgs()  — 计算期望的组织列表
- _compute_expected_groups() — 计算期望的分组列表
- _compute_expected_teams() — 计算期望的队伍列表
- push_contest_to_domjudge() 的编排逻辑（对比 + 增删改决策）
- cleanup_contest_entities() 的编排逻辑
"""

import concurrent.futures
import re
from datetime import datetime
from typing import Callable, Optional

import httpx
from sqlalchemy.orm import Session

from app.models.account import OjConfig
from app.models.contest import (
    Contest,
    ContestAccount,
    ContestOjEntity,
    GroupRoomMapping,
)
from app.models.registration import Registration, RegistrationForm
from app.services.domjudge_web import DomjudgeWebClient, get_web_client

# 删除操作并发数（DOMjudge 通常单机部署，不宜太高）
DELETE_CONCURRENCY = 5
# 推送操作并发数
PUSH_CONCURRENCY = 10


def _slugify(text: str) -> str:
    """将中文/特殊字符转为安全 ID 片段（保留字母数字、中文和连字符）。"""
    slug = re.sub(r"[^\w\u4e00-\u9fff-]", "", text)
    return slug[:50] if slug else "unknown"


def _ascii_slugify(text: str) -> str:
    """将文本转为纯 ASCII 的 URL-safe slug（用于 DOMjudge externalid，不接受中文）。

    中文字符用其 UTF-8 hex 编码替代，确保唯一性和可逆性。
    """
    parts = []
    for ch in text:
        if ch.isascii() and (ch.isalnum() or ch in "-_"):
            parts.append(ch)
        elif ch == " ":
            parts.append("-")
        else:
            # 非 ASCII 字符用 hex 编码
            parts.append(ch.encode("utf-8").hex())
    slug = "".join(parts)
    return slug[:80] if slug else "unknown"


def _get_tracked_entities(db: Session, contest_id: int, entity_type: str) -> dict[str, ContestOjEntity]:
    """获取已跟踪的实体，返回 {entity_id: entity} 字典。"""
    entities = (
        db.query(ContestOjEntity)
        .filter(
            ContestOjEntity.contest_id == contest_id,
            ContestOjEntity.entity_type == entity_type,
        )
        .all()
    )
    return {e.entity_id: e for e in entities}


def _track_entity(db: Session, contest_id: int, entity_type: str, entity_id: str, entity_name: str = ""):
    """记录已推送的实体。"""
    existing = (
        db.query(ContestOjEntity)
        .filter(
            ContestOjEntity.contest_id == contest_id,
            ContestOjEntity.entity_type == entity_type,
            ContestOjEntity.entity_id == entity_id,
        )
        .first()
    )
    if not existing:
        db.add(ContestOjEntity(
            contest_id=contest_id,
            entity_type=entity_type,
            entity_id=entity_id,
            entity_name=entity_name,
        ))


def _untrack_entity(db: Session, contest_id: int, entity_type: str, entity_id: str):
    """移除实体跟踪记录。"""
    db.query(ContestOjEntity).filter(
        ContestOjEntity.contest_id == contest_id,
        ContestOjEntity.entity_type == entity_type,
        ContestOjEntity.entity_id == entity_id,
    ).delete()


def _dj_post(oj_config: OjConfig, path: str, data: dict) -> httpx.Response:
    """POST 到 DOMjudge API。"""
    with httpx.Client(timeout=30) as client:
        return client.post(
            f"{oj_config.base_url}{path}",
            data=data,
            auth=(oj_config.username, oj_config.password),
        )


# ==================== 批量删除基础设施 ====================


def _fetch_id_maps(base_url: str, auth: tuple[str, str]) -> tuple[dict[str, int], dict[str, int]]:
    """一次性获取 DOMjudge 上所有 user 和 team 的 ID 映射。

    返回: (user_map: {username -> userid}, team_map: {external_id -> teamid})
    """
    user_map: dict[str, int] = {}
    team_map: dict[str, int] = {}
    try:
        with httpx.Client(timeout=30) as client:
            # 获取所有 users
            resp = client.get(f"{base_url}/api/v4/users", auth=auth)
            if resp.status_code == 200:
                for u in resp.json():
                    uname = u.get("username", "")
                    uid = u.get("userid")
                    if uname and uid:
                        user_map[uname] = uid
            # 获取所有 teams
            resp = client.get(f"{base_url}/api/v4/teams", auth=auth)
            if resp.status_code == 200:
                for t in resp.json():
                    # team 的 external id（即我们设置的 id）
                    ext_id = t.get("externalid") or t.get("id", "")
                    tid = t.get("teamid")
                    if ext_id and tid:
                        team_map[ext_id] = tid
    except Exception:
        pass
    return user_map, team_map


def _batch_delete(
    oj_config: OjConfig,
    to_delete: list[tuple[str, str]],
    user_id_map: dict[str, int] | None = None,
    team_id_map: dict[str, int] | None = None,
) -> list[str]:
    """并发批量删除 user/team。

    to_delete: [(entity_type, entity_id), ...] — entity_type 为 "user" 或 "team"
    返回: 错误列表
    """
    if not to_delete:
        return []

    base_url = oj_config.base_url.rstrip("/")
    auth = (oj_config.username, oj_config.password)

    # 如果没有预查询的 ID 映射，先批量获取
    if user_id_map is None or team_id_map is None:
        user_id_map, team_id_map = _fetch_id_maps(base_url, auth)

    errors: list[str] = []
    pool_size = min(DELETE_CONCURRENCY, len(to_delete))

    # 先用缓存的 client 登录一次，获取 session cookie
    shared_wc = get_web_client(oj_config.id, oj_config.base_url, oj_config.username, oj_config.password)
    shared_wc._ensure_login()
    # 复制 cookie jar 供线程使用
    shared_cookies = dict(shared_wc.client.cookies)

    # 使用 thread-local 存储每个线程独立的 WebClient
    import threading
    _thread_local = threading.local()

    def _get_thread_client() -> DomjudgeWebClient:
        """每个线程获取自己独立的 WebClient，复用已有的 session cookie（免登录）"""
        if not hasattr(_thread_local, "wc"):
            wc = DomjudgeWebClient(oj_config.base_url, oj_config.username, oj_config.password)
            # 注入共享的 session cookie，跳过登录
            wc.client.cookies.update(shared_cookies)
            wc._logged_in = True
            wc._last_verified = __import__("time").time()
            _thread_local.wc = wc
        return _thread_local.wc

    def _do_delete(item: tuple[str, str]) -> str | None:
        etype, eid = item
        wc = _get_thread_client()
        try:
            if etype == "user":
                numeric_id = user_id_map.get(eid)
                if numeric_id:
                    result = wc.delete_user(numeric_id)
                    # 如果失败可能是 session 过期，重试一次
                    if not result.get("ok") and "Delete failed" in result.get("error", ""):
                        wc._logged_in = False
                        wc._ensure_login()
                        wc.delete_user(numeric_id)
            elif etype == "team":
                numeric_id = team_id_map.get(eid)
                if numeric_id:
                    result = wc.delete_team(numeric_id)
                    if not result.get("ok") and "Delete failed" in result.get("error", ""):
                        wc._logged_in = False
                        wc._ensure_login()
                        wc.delete_team(numeric_id)
        except Exception as e:
            return f"删除 {etype} {eid}: {str(e)[:100]}"
        return None

    try:
        with concurrent.futures.ThreadPoolExecutor(max_workers=pool_size) as executor:
            results = list(executor.map(_do_delete, to_delete))
        for r in results:
            if r:
                errors.append(r)
    finally:
        # 清理所有线程的 client（无法直接访问其他线程的 local，依赖 GC）
        pass

    return errors


# ==================== 计算期望状态 ====================


def _compute_expected_orgs(db: Session, contest: Contest, form_fields: list) -> dict[str, str]:
    """计算期望的 Organization 集合。返回 {org_id: school_name}。"""
    accounts = (
        db.query(ContestAccount)
        .filter(ContestAccount.contest_id == contest.id)
        .all()
    )
    schools: set[str] = set()
    for account in accounts:
        if not account.registration_id:
            continue
        reg = db.query(Registration).filter(Registration.id == account.registration_id).first()
        if not reg or not reg.data:
            continue
        for field in form_fields:
            if field.get("label") == "学校" or field.get("key") == "学校":
                school = str(reg.data.get(field["key"], ""))
                if school:
                    schools.add(school)
                break
    return {f"{contest.prefix}{_slugify(s)}": s for s in schools}


def _compute_expected_groups(db: Session, contest: Contest) -> dict[str, str]:
    """计算期望的 Group 集合。返回 {group_id: group_name}。"""
    mappings = (
        db.query(GroupRoomMapping.group_name)
        .filter(GroupRoomMapping.contest_id == contest.id)
        .distinct()
        .all()
    )
    group_names = [m[0] for m in mappings]
    if not group_names:
        group_names = ["__default__"]
    return {f"{contest.prefix}{_slugify(g)}": g for g in group_names}


def _compute_expected_teams(
    db: Session, contest: Contest, form_fields: list, source_groups: dict, account_type: str = "contest"
) -> dict[str, dict]:
    """计算期望的 Team 集合。返回 {team_id: {name, org_id, group_id, password}}。"""
    accounts = (
        db.query(ContestAccount)
        .filter(
            ContestAccount.contest_id == contest.id,
            ContestAccount.account_type == account_type,
        )
        .all()
    )
    teams = {}
    for account in accounts:
        org_id = ""
        group_id = f"{contest.prefix}__default__"

        if account.registration_id:
            reg = db.query(Registration).filter(Registration.id == account.registration_id).first()
            if reg:
                # org
                if reg.data:
                    for field in form_fields:
                        if field.get("label") == "学校" or field.get("key") == "学校":
                            school = str(reg.data.get(field["key"], ""))
                            if school:
                                org_id = f"{contest.prefix}{_slugify(school)}"
                            break
                # group
                group_value = source_groups.get(reg.source, "")
                if group_value:
                    group_id = f"{contest.prefix}{_slugify(group_value)}"

        teams[account.username] = {
            "name": account.display_name or account.username,
            "org_id": org_id,
            "group_id": group_id,
        }
    return teams


# ==================== 同步逻辑 ====================


def push_contest_to_domjudge(
    db: Session,
    contest_id: int,
    account_type: str = "contest",
    force: bool = False,
    progress_cb: Optional[Callable[[int, int, int, list[str]], None]] = None,
) -> dict:
    """增删改同步比赛数据到 DOMjudge。

    account_type: "contest" 推送正赛账号，"warmup" 推送热身赛账号
    force: True 时强制重新推送所有账号（先删除已有的 team+user 再重建）
    progress_cb: 可选回调 (success, failed, total, errors)，用于实时报告进度

    对比本地期望状态和已跟踪的推送记录，执行：
    - 新增：本地有、DOMjudge 没有 → 创建
    - 删除：DOMjudge 有、本地没有 → 删除
    - 更新：team 的 group/org 变化 → 删除旧 team+user 重建

    推送顺序：Organization → Group → Team+User
    删除顺序：User → Team → Group → Organization

    返回: {"success": int, "failed": int, "errors": list[str]}
    """
    contest = db.query(Contest).filter(Contest.id == contest_id).first()
    if not contest:
        return {"success": 0, "failed": 0, "errors": ["比赛不存在"]}

    # 恢复上次中断的 pushing 状态账号为 pending（只恢复对应类型）
    db.query(ContestAccount).filter(
        ContestAccount.contest_id == contest_id,
        ContestAccount.account_type == account_type,
        ContestAccount.push_status == "pushing",
    ).update({"push_status": "pending"})
    db.commit()

    oj_config = db.query(OjConfig).filter(OjConfig.id == contest.oj_config_id).first()
    if not oj_config:
        return {"success": 0, "failed": 0, "errors": ["OJ 配置不存在"]}

    form = db.query(RegistrationForm).filter(RegistrationForm.id == contest.form_id).first()
    form_fields = form.fields if form else []
    source_groups = form.source_groups if form else {}

    results = {"success": 0, "failed": 0, "errors": []}

    # --- 强制模式：清除所有已推送的 team+user，重置账号状态 ---
    if force:
        # 只删除当前 account_type 对应的 team/user
        current_type_usernames = {
            a[0] for a in db.query(ContestAccount.username).filter(
                ContestAccount.contest_id == contest_id,
                ContestAccount.account_type == account_type,
            ).all()
        }
        tracked_teams_old = _get_tracked_entities(db, contest_id, "team")
        tracked_users_old = _get_tracked_entities(db, contest_id, "user")

        # 收集需要删除的实体（先 user 后 team）
        force_delete_list: list[tuple[str, str]] = []
        for uid in tracked_users_old:
            if uid in current_type_usernames:
                force_delete_list.append(("user", uid))
        for tid in tracked_teams_old:
            if tid in current_type_usernames:
                force_delete_list.append(("team", tid))

        # 批量预查询 ID + 并发删除
        base_url = oj_config.base_url.rstrip("/")
        auth = (oj_config.username, oj_config.password)
        user_id_map, team_id_map = _fetch_id_maps(base_url, auth)
        _batch_delete(oj_config, force_delete_list, user_id_map, team_id_map)

        # 清除跟踪记录
        for uid in tracked_users_old:
            if uid in current_type_usernames:
                _untrack_entity(db, contest_id, "user", uid)
        for tid in tracked_teams_old:
            if tid in current_type_usernames:
                _untrack_entity(db, contest_id, "team", tid)
        # 清除当前 account_type 的 group 跟踪（会重新创建）
        for gid in list(_get_tracked_entities(db, contest_id, "group").keys()):
            if gid.startswith(f"{account_type}:"):
                _untrack_entity(db, contest_id, "group", gid)
        # 重置当前类型账号为 pending
        db.query(ContestAccount).filter(
            ContestAccount.contest_id == contest_id,
            ContestAccount.account_type == account_type,
        ).update({"push_status": "pending", "pushed_at": None, "push_error": None})
        db.commit()

    # 计算期望状态
    expected_orgs = _compute_expected_orgs(db, contest, form_fields)
    expected_groups = _compute_expected_groups(db, contest)
    expected_teams = _compute_expected_teams(db, contest, form_fields, source_groups, account_type)

    # 确定当前推送的目标 DOMjudge 比赛 ID
    if account_type == "warmup":
        oj_cid = contest.oj_warmup_id or f"{contest.prefix}-warmup"
    else:
        oj_cid = contest.oj_contest_id or contest.prefix

    # 获取已跟踪状态
    tracked_orgs = _get_tracked_entities(db, contest_id, "organization")
    tracked_groups = _get_tracked_entities(db, contest_id, "group")
    tracked_teams = _get_tracked_entities(db, contest_id, "team")
    tracked_users = _get_tracked_entities(db, contest_id, "user")

    # 获取另一类型的 username，避免误删
    other_type_usernames = {
        a[0] for a in db.query(ContestAccount.username).filter(
            ContestAccount.contest_id == contest_id,
            ContestAccount.account_type != account_type,
        ).all()
    }

    # --- 1. 删除多余的 User + Team + 需要重建的 Team（合并为一次批量删除）---
    teams_to_delete = set(tracked_teams.keys()) - set(expected_teams.keys()) - other_type_usernames

    # --- 2. 检测需要更新的 Team（group/org 变化 → 删除重建）---
    teams_to_recreate: set[str] = set()
    for team_id, expected in expected_teams.items():
        if team_id in tracked_teams:
            account = (
                db.query(ContestAccount)
                .filter(
                    ContestAccount.contest_id == contest_id,
                    ContestAccount.username == team_id,
                    ContestAccount.push_status == "pushed",
                )
                .first()
            )
            if account:
                tracked_entity = tracked_teams[team_id]
                # entity_name 格式: "display_name|org_id|group_id"
                parts = tracked_entity.entity_name.split("|")
                if len(parts) == 3:
                    old_org_id, old_group_id = parts[1], parts[2]
                    if old_org_id != expected["org_id"] or old_group_id != expected["group_id"]:
                        teams_to_recreate.add(team_id)

    # 合并所有需要删除的实体，一次性批量删除
    all_delete_ids = teams_to_delete | teams_to_recreate
    if all_delete_ids:
        delete_list: list[tuple[str, str]] = []
        for tid in all_delete_ids:
            if tid in tracked_users:
                delete_list.append(("user", tid))
            delete_list.append(("team", tid))

        # 批量预查询 + 并发删除
        base_url_del = oj_config.base_url.rstrip("/")
        auth_del = (oj_config.username, oj_config.password)
        uid_map, tid_map = _fetch_id_maps(base_url_del, auth_del)
        del_errors = _batch_delete(oj_config, delete_list, uid_map, tid_map)
        results["errors"].extend(del_errors)

        # 更新跟踪记录和账号状态
        for tid in all_delete_ids:
            if tid in tracked_users:
                _untrack_entity(db, contest_id, "user", tid)
            _untrack_entity(db, contest_id, "team", tid)
            db.query(ContestAccount).filter(
                ContestAccount.contest_id == contest_id,
                ContestAccount.username == tid,
            ).update({"push_status": "pending", "pushed_at": None, "push_error": None})

    # --- 3. 删除多余的 Group（只处理当前 account_type 的）---
    current_type_tracked_groups = {k: v for k, v in tracked_groups.items() if k.startswith(f"{account_type}:")}
    current_type_group_ids = {k.split(":", 1)[1] for k in current_type_tracked_groups.keys()}
    groups_to_delete_ids = current_type_group_ids - set(expected_groups.keys())
    for group_id in groups_to_delete_ids:
        _untrack_entity(db, contest_id, "group", f"{account_type}:{group_id}")

    # --- 4. 删除多余的 Organization ---
    orgs_to_delete = set(tracked_orgs.keys()) - set(expected_orgs.keys())
    for org_id in orgs_to_delete:
        # DOMjudge 不支持通过 API/Web 删除 org，只记录
        _untrack_entity(db, contest_id, "organization", org_id)

    db.commit()

    # DOMjudge 连接信息（org/group 验证和串行预处理都需要）
    base_url = oj_config.base_url.rstrip("/")
    auth = (oj_config.username, oj_config.password)

    # --- 5. 创建/确认 Organization ---
    # 非 force 模式下，已 tracked 的 org 直接跳过验证（信任本地记录）
    for org_id, school_name in expected_orgs.items():
        if org_id in tracked_orgs:
            if not force:
                continue
            # force 模式才逐个验证
            try:
                with httpx.Client(timeout=10) as oc:
                    resp = oc.get(f"{base_url}/api/v4/organizations/{org_id}", auth=auth)
                    if resp.status_code == 404:
                        _untrack_entity(db, contest_id, "organization", org_id)
                    else:
                        continue
            except Exception:
                continue
        try:
            resp = _dj_post(oj_config, "/api/v4/organizations", {"id": org_id, "name": school_name})
            if resp.status_code not in (200, 201, 409):
                resp.raise_for_status()
            _track_entity(db, contest_id, "organization", org_id, school_name)
        except Exception as e:
            results["errors"].append(f"Organization {school_name}: {str(e)[:100]}")

    # --- 6. 创建/确认 Group（每个 account_type 独立的 category）---
    # 正赛和热身赛各自有独立的 category，不共用
    # external_id 格式: {prefix}-{account_type}-{group_name}
    for group_id, group_name in expected_groups.items():
        tracked_key = f"{account_type}:{group_id}"
        group_ext_id = f"{contest.prefix}-{account_type}-{_ascii_slugify(group_name)}"

        if tracked_key in tracked_groups:
            if not force:
                # 非 force 模式：验证 group 是否仍存在于 DOMjudge
                entity_name_raw = tracked_groups[tracked_key].entity_name
                actual_gid = entity_name_raw.split("|")[0] if entity_name_raw else group_id
                if account_type == "warmup":
                    verify_cid = contest.oj_warmup_id or f"{contest.prefix}-warmup"
                else:
                    verify_cid = contest.oj_contest_id or contest.prefix
                try:
                    with httpx.Client(timeout=10) as gc:
                        resp = gc.get(f"{base_url}/api/v4/contests/{verify_cid}/groups/{actual_gid}", auth=auth)
                        if resp.status_code == 200:
                            # 存在，补全缺失的 categoryid
                            if entity_name_raw and "|" not in entity_name_raw:
                                cat_id = resp.json().get("categoryid")
                                if cat_id:
                                    tracked_groups[tracked_key].entity_name = f"{actual_gid}|{cat_id}"
                            continue
                        elif resp.status_code == 404:
                            # Group 已被删除，清除本地记录，继续往下走重新创建
                            _untrack_entity(db, contest_id, "group", tracked_key)
                            del tracked_groups[tracked_key]
                            # 不 continue，让代码走到下面的「创建新 category」逻辑
                        else:
                            continue
                except Exception:
                    continue
            else:
                # force 模式：验证是否还存在于 DOMjudge
                entity_name_raw = tracked_groups[tracked_key].entity_name
                actual_gid = entity_name_raw.split("|")[0] if entity_name_raw else group_id
                # 用当前 account_type 对应的 contest 去查询 group
                if account_type == "warmup":
                    verify_cid = contest.oj_warmup_id or f"{contest.prefix}-warmup"
                else:
                    verify_cid = contest.oj_contest_id or contest.prefix
                try:
                    with httpx.Client(timeout=10) as gc:
                        resp = gc.get(
                            f"{base_url}/api/v4/contests/{verify_cid}/groups/{actual_gid}",
                            auth=auth,
                        )
                        if resp.status_code == 404:
                            # Group 已被删除，清除本地记录，继续往下走重新创建
                            _untrack_entity(db, contest_id, "group", tracked_key)
                            del tracked_groups[tracked_key]
                            # 不 continue，让代码走到下面的「创建新 category」逻辑
                        elif resp.status_code == 200:
                            # 存在，确保 external_id 正确
                            existing = resp.json()
                            # 获取 categoryid
                            cat_id = existing.get("categoryid")
                            if not cat_id:
                                # 从 entity_name 中取
                                parts = entity_name_raw.split("|") if entity_name_raw else []
                                cat_id = parts[1] if len(parts) >= 2 else None

                            # 补全 entity_name 中缺失的 categoryid
                            if cat_id and "|" not in (entity_name_raw or ""):
                                tracked_entity = tracked_groups[tracked_key]
                                tracked_entity.entity_name = f"{actual_gid}|{cat_id}"

                            if existing.get("externalid") != group_ext_id and existing.get("id") != group_ext_id:
                                # external_id 不对，通过 Web 修正
                                if cat_id:
                                    wc = get_web_client(oj_config.id, oj_config.base_url, oj_config.username, oj_config.password)
                                    wc.set_group_external_id(int(cat_id), group_ext_id, group_name)
                                    # 更新 tracked entity_name
                                    tracked_entity = tracked_groups[tracked_key]
                                    tracked_entity.entity_name = f"{group_ext_id}|{cat_id}"
                            continue
                        else:
                            continue
                except Exception:
                    continue

        # 创建新 category
        try:
            # 用当前 account_type 对应的 contest-scoped API 创建 group
            if account_type == "warmup":
                create_cid = contest.oj_warmup_id or f"{contest.prefix}-warmup"
            else:
                create_cid = contest.oj_contest_id or contest.prefix
            resp = _dj_post(oj_config, f"/api/v4/contests/{create_cid}/groups", {
                "name": group_name,
            })
            if resp.status_code in (200, 201):
                resp_data = resp.json()
                actual_group_id = resp_data.get("id", group_id)
                # 获取 categoryid：查询 API 拿到完整信息
                category_id = resp_data.get("categoryid")
                if not category_id:
                    try:
                        with httpx.Client(timeout=10) as gc:
                            gresp = gc.get(
                                f"{base_url}/api/v4/contests/{create_cid}/groups/{actual_group_id}",
                                auth=auth,
                            )
                            if gresp.status_code == 200:
                                category_id = gresp.json().get("categoryid")
                    except Exception:
                        pass

                # 通过 Web 设置 external id（API 创建时无法指定 external_id）
                if category_id:
                    wc = get_web_client(oj_config.id, oj_config.base_url, oj_config.username, oj_config.password)
                    result = wc.set_group_external_id(int(category_id), group_ext_id, group_name)
                    if result["ok"]:
                        # 验证：通过 API 确认 external_id 确实生效了
                        try:
                            with httpx.Client(timeout=10) as vc:
                                vresp = vc.get(
                                    f"{base_url}/api/v4/contests/{create_cid}/groups/{group_ext_id}",
                                    auth=auth,
                                )
                                if vresp.status_code == 200:
                                    actual_group_id = group_ext_id
                                # 如果验证失败，保持 actual_group_id 为原始 id
                        except Exception:
                            pass
                    else:
                        # external_id 设置失败，记录警告但继续
                        # 使用 category_id 作为 group 引用（DOMjudge 内部数字 ID 始终有效）
                        results["errors"].append(
                            f"Group {group_name}: external_id 设置失败 ({result.get('error', '')}), "
                            f"使用内部 ID {category_id}"
                        )
                        actual_group_id = str(category_id)
                # entity_name 格式: "actual_group_id|categoryid"
                entity_name_val = f"{actual_group_id}|{category_id}" if category_id else f"{actual_group_id}"
                _track_entity(db, contest_id, "group", tracked_key, entity_name_val)
            elif resp.status_code == 409:
                # 已存在，查找已有的
                try:
                    with httpx.Client(timeout=10) as gc:
                        gresp = gc.get(
                            f"{base_url}/api/v4/contests/{create_cid}/groups/{group_ext_id}",
                            auth=auth,
                        )
                        if gresp.status_code == 200:
                            gdata = gresp.json()
                            cat_id = gdata.get("categoryid", "")
                            _track_entity(db, contest_id, "group", tracked_key, f"{group_ext_id}|{cat_id}")
                        else:
                            # 找不到，用 name 匹配
                            gresp2 = gc.get(f"{base_url}/api/v4/contests/{create_cid}/groups", auth=auth)
                            if gresp2.status_code == 200:
                                for g in gresp2.json():
                                    if g.get("name") == group_name:
                                        cat_id = g.get("categoryid", "")
                                        _track_entity(db, contest_id, "group", tracked_key, f"{g['id']}|{cat_id}")
                                        break
                                else:
                                    _track_entity(db, contest_id, "group", tracked_key, group_id)
                            else:
                                _track_entity(db, contest_id, "group", tracked_key, group_id)
                except Exception:
                    _track_entity(db, contest_id, "group", tracked_key, group_id)
            else:
                resp.raise_for_status()
        except Exception as e:
            results["errors"].append(f"Group {group_name}: {str(e)[:100]}")

    db.commit()

    # --- 7. 创建新的 Team + User（并发推送）---
    pending_accounts = (
        db.query(ContestAccount)
        .filter(
            ContestAccount.contest_id == contest_id,
            ContestAccount.account_type == account_type,
            ContestAccount.push_status.in_(["pending", "failed"]),
        )
        .order_by(ContestAccount.id)
        .all()
    )

    total_to_push = len(pending_accounts)
    pre_phase_done = results["success"] + results["failed"]
    total_operations = pre_phase_done + total_to_push

    if progress_cb:
        progress_cb(results["success"], results["failed"], total_operations, results["errors"])

    # 预先查找 group id 映射（避免并发时重复查询 DB）
    tracked_groups_cache = _get_tracked_entities(db, contest_id, "group")

    # 验证 group 在 DOMjudge 上确实存在（避免 team 创建时触发 auto-create）
    valid_group_ids: set[str] = set()
    group_verify_failed = False
    if tracked_groups_cache:
        verify_cid = contest.oj_warmup_id if account_type == "warmup" else (contest.oj_contest_id or contest.prefix)
        try:
            with httpx.Client(timeout=10) as gc:
                gresp = gc.get(f"{base_url}/api/v4/contests/{verify_cid}/groups", auth=auth)
                if gresp.status_code == 200:
                    for g in gresp.json():
                        valid_group_ids.add(str(g.get("id", "")))
                        if g.get("externalid"):
                            valid_group_ids.add(g["externalid"])
                else:
                    group_verify_failed = True
        except Exception:
            group_verify_failed = True

    # 验证 organization 在 DOMjudge 上确实存在（避免 team 创建时触发 auto-create）
    valid_org_ids: set[str] = set()
    org_verify_failed = False
    try:
        with httpx.Client(timeout=10) as oc:
            oresp = oc.get(f"{base_url}/api/v4/organizations", auth=auth)
            if oresp.status_code == 200:
                for o in oresp.json():
                    oid = o.get("id", "")
                    if oid:
                        valid_org_ids.add(oid)
            else:
                org_verify_failed = True
    except Exception:
        org_verify_failed = True

    # 如果验证请求失败，记录警告（推送仍继续，但可能触发 auto-create）
    if group_verify_failed:
        results["errors"].append(
            "⚠️ 无法验证 DOMjudge groups 列表，group_id 可能无效（有 auto-create 风险）"
        )
    if org_verify_failed:
        results["errors"].append(
            "⚠️ 无法验证 DOMjudge organizations 列表，org_id 可能无效（有 auto-create 风险）"
        )

    # 准备推送任务数据（纯数据，不含 DB 对象）
    push_tasks = []
    for account in pending_accounts:
        team_id = account.username
        expected = expected_teams.get(team_id)
        if not expected:
            continue
        # 解析 group id（tracked_key 格式: account_type:group_id）
        actual_gid = ""
        if expected["group_id"]:
            tracked_key = f"{account_type}:{expected['group_id']}"
            tracked_group = tracked_groups_cache.get(tracked_key)
            if tracked_group and tracked_group.entity_name:
                # entity_name 格式: "actual_group_id|categoryid" 或 "actual_group_id"
                actual_gid = tracked_group.entity_name.split("|")[0]
            else:
                actual_gid = expected["group_id"]

        # 验证 group_id 在 DOMjudge 上确实存在，避免触发 auto-create
        if actual_gid and valid_group_ids and actual_gid not in valid_group_ids:
            results["errors"].append(
                f"Team {team_id}: group '{actual_gid}' 在 OJ 上不存在，跳过 group 关联"
            )
            actual_gid = ""  # 不传无效的 group_id

        # 验证 org_id 在 DOMjudge 上确实存在，避免触发 auto-create
        actual_org_id = expected["org_id"]
        if actual_org_id and valid_org_ids and actual_org_id not in valid_org_ids:
            results["errors"].append(
                f"Team {team_id}: organization '{actual_org_id}' 在 OJ 上不存在，跳过 org 关联"
            )
            actual_org_id = ""  # 不传无效的 org_id

        push_tasks.append({
            "account_id": account.id,
            "team_id": team_id,
            "name": expected["name"],
            "org_id": actual_org_id,
            "group_id": actual_gid,
            "password": account.password,
        })

    # 标记所有待推送为 pushing
    for account in pending_accounts:
        account.push_status = "pushing"
    db.commit()

    # --- 预处理：批量检查并删除已存在的 team/user（避免创建时冲突）---
    if push_tasks:
        # 批量获取 DOMjudge 上所有 user/team 的 ID 映射
        pre_user_map, pre_team_map = _fetch_id_maps(base_url, auth)
        # 筛选出已存在于 DOMjudge 的 team/user
        pre_delete_list: list[tuple[str, str]] = []
        for task in push_tasks:
            tid = task["team_id"]
            if tid in pre_user_map:
                pre_delete_list.append(("user", tid))
            if tid in pre_team_map:
                pre_delete_list.append(("team", tid))
        if pre_delete_list:
            _batch_delete(oj_config, pre_delete_list, pre_user_map, pre_team_map)

    # --- 并发推送（纯 HTTP 创建）---

    def _push_one(task: dict) -> dict:
        """推送单个 team+user，返回结果"""
        team_id = task["team_id"]
        try:
            with httpx.Client(timeout=30) as client:
                # 创建 team
                team_data: dict = {
                    "id": team_id,
                    "name": task["name"],
                    "display_name": task["name"],
                }
                if task["org_id"]:
                    team_data["organization_id"] = task["org_id"]
                if task["group_id"]:
                    team_data["group_ids[]"] = task["group_id"]

                resp = client.post(f"{base_url}/api/v4/teams", data=team_data, auth=auth)
                if resp.status_code not in (200, 201):
                    return {"team_id": team_id, "ok": False, "error": f"Team: HTTP {resp.status_code} {resp.text[:100]}"}

                # 创建 user
                user_data = {
                    "username": team_id,
                    "name": task["name"],
                    "password": task["password"],
                    "enabled": "true",
                    "team_id": team_id,
                    "roles[]": "team",
                }
                resp = client.post(f"{base_url}/api/v4/users", data=user_data, auth=auth)
                if resp.status_code not in (200, 201):
                    return {"team_id": team_id, "ok": False, "error": f"User: HTTP {resp.status_code} {resp.text[:100]}"}

            return {"team_id": team_id, "ok": True, "error": None}
        except Exception as e:
            return {"team_id": team_id, "ok": False, "error": str(e)[:200]}

    # 执行并发推送
    account_map = {a.username: a for a in pending_accounts}

    with concurrent.futures.ThreadPoolExecutor(max_workers=PUSH_CONCURRENCY) as executor:
        futures = {executor.submit(_push_one, task): task for task in push_tasks}

        for future in concurrent.futures.as_completed(futures):
            result = future.result()
            team_id = result["team_id"]
            account = account_map.get(team_id)
            if not account:
                continue

            if result["ok"]:
                account.push_status = "pushed"
                account.pushed_at = datetime.utcnow()
                account.push_error = None
                expected = expected_teams.get(team_id, {})
                entity_meta = f"{expected.get('name', '')}|{expected.get('org_id', '')}|{expected.get('group_id', '')}"
                _track_entity(db, contest_id, "team", team_id, entity_meta)
                _track_entity(db, contest_id, "user", team_id, team_id)
                results["success"] += 1
            else:
                account.push_status = "failed"
                account.push_error = result["error"]
                results["failed"] += 1
                results["errors"].append(f"{team_id}: {result['error']}")

            db.commit()

            if progress_cb:
                progress_cb(
                    results["success"], results["failed"],
                    total_operations,
                    results["errors"],
                )

    # --- 8. 推送完成后，更新比赛的 teamCategories（限制参赛分组）---
    # 收集当前 account_type 的 group 的 categoryid
    tracked_groups_final = _get_tracked_entities(db, contest_id, "group")
    current_type_groups_final = {k: v for k, v in tracked_groups_final.items() if k.startswith(f"{account_type}:")}
    # entity_name 格式: "actual_group_id|categoryid"
    target_cat_ids: list[str] = []
    for e in current_type_groups_final.values():
        if e.entity_name:
            parts = e.entity_name.split("|")
            if len(parts) >= 2 and parts[1]:
                target_cat_ids.append(str(parts[1]))

    if target_cat_ids:
        try:
            if account_type == "warmup":
                oj_cid_ext = contest.oj_warmup_id or f"{contest.prefix}-warmup"
            else:
                oj_cid_ext = contest.oj_contest_id or contest.prefix
            if oj_cid_ext:
                contest_cid = None
                with httpx.Client(timeout=10) as c:
                    resp = c.get(f"{base_url}/api/v4/contests/{oj_cid_ext}", auth=auth)
                    if resp.status_code == 200:
                        cdata = resp.json()
                        contest_cid = cdata.get("cid") or cdata.get("id")
                if contest_cid:
                    wc = get_web_client(oj_config.id, oj_config.base_url, oj_config.username, oj_config.password)
                    wc.update_contest_settings(contest_cid, {
                        "teamCategoryIds": target_cat_ids,
                        "openToAllTeams": False,
                    })
        except Exception:
            pass

    return results


# ==================== 归档清理 ====================


def cleanup_contest_entities(db: Session, contest_id: int) -> dict:
    """归档清理：删除该比赛推送到 DOMjudge 的所有实体。

    删除顺序：user → team → group(category) → organization → contest
    通过 external_id 前缀识别属于该比赛的资产。
    """
    contest = db.query(Contest).filter(Contest.id == contest_id).first()
    if not contest:
        return {"deleted": 0, "failed": 0, "errors": ["比赛不存在"]}

    oj_config = db.query(OjConfig).filter(OjConfig.id == contest.oj_config_id).first()
    if not oj_config:
        return {"deleted": 0, "failed": 0, "errors": ["OJ 配置不存在"]}

    base_url = oj_config.base_url.rstrip("/")
    auth = (oj_config.username, oj_config.password)
    results = {"deleted": 0, "failed": 0, "errors": []}

    # --- 1. 删除 user + team（批量并发）---
    delete_list: list[tuple[str, str]] = []
    for entity_type in ["user", "team"]:
        entities = (
            db.query(ContestOjEntity)
            .filter(
                ContestOjEntity.contest_id == contest_id,
                ContestOjEntity.entity_type == entity_type,
            )
            .all()
        )
        for entity in entities:
            delete_list.append((entity_type, entity.entity_id))

    if delete_list:
        del_errors = _batch_delete(oj_config, delete_list)
        results["errors"].extend(del_errors)
        results["failed"] += len(del_errors)
        results["deleted"] += len(delete_list) - len(del_errors)

    # --- 2. 删除 group (category) — 通过 API 查找以 prefix 开头的 category ---
    wc = get_web_client(oj_config.id, oj_config.base_url, oj_config.username, oj_config.password)

    # 查询所有 groups，找到以比赛 prefix 开头的（我们创建的）
    try:
        with httpx.Client(timeout=10) as client:
            # 用正赛 contest scope 查
            cid_contest = contest.oj_contest_id or contest.prefix
            resp = client.get(f"{base_url}/api/v4/contests/{cid_contest}/groups", auth=auth)
            all_groups = resp.json() if resp.status_code == 200 else []
            # 也查热身赛
            cid_warmup = contest.oj_warmup_id
            if cid_warmup:
                resp2 = client.get(f"{base_url}/api/v4/contests/{cid_warmup}/groups", auth=auth)
                if resp2.status_code == 200:
                    existing_ids = {g["id"] for g in all_groups}
                    for g in resp2.json():
                        if g["id"] not in existing_ids:
                            all_groups.append(g)

        for g in all_groups:
            gid = g.get("id", "")
            if gid.startswith(f"{contest.prefix}-"):
                cat_id = g.get("categoryid")
                if cat_id:
                    try:
                        wc.delete_category(int(cat_id))
                        results["deleted"] += 1
                    except Exception as e:
                        results["failed"] += 1
                        results["errors"].append(f"删除 category {gid}: {str(e)[:100]}")
    except Exception as e:
        results["errors"].append(f"查询 groups 失败: {str(e)[:100]}")

    # --- 3. 删除 organization (affiliation) — 以 prefix 开头的 ---
    try:
        with httpx.Client(timeout=10) as client:
            resp = client.get(f"{base_url}/api/v4/organizations", auth=auth)
            if resp.status_code == 200:
                for org in resp.json():
                    org_id = org.get("id", "")
                    if org_id.startswith(contest.prefix):
                        # DOMjudge API 中 organization 的数字 ID 字段是 affilid
                        org_numeric_id = org.get("affilid")
                        if org_numeric_id:
                            try:
                                wc.delete_organization(int(org_numeric_id))
                                results["deleted"] += 1
                            except Exception:
                                results["failed"] += 1
    except Exception as e:
        results["errors"].append(f"清理 affiliations 失败: {str(e)[:100]}")

    # --- 4. 删除 DOMjudge 上的比赛 ---
    for cid_ext in [contest.oj_contest_id, contest.oj_warmup_id]:
        if not cid_ext:
            continue
        try:
            with httpx.Client(timeout=10) as client:
                resp = client.get(f"{base_url}/api/v4/contests/{cid_ext}", auth=auth)
                if resp.status_code == 200:
                    numeric_cid = resp.json().get("cid")
                    if numeric_cid:
                        wc.delete_contest(int(numeric_cid))
                        results["deleted"] += 1
        except Exception as e:
            results["failed"] += 1
            results["errors"].append(f"删除 contest {cid_ext}: {str(e)[:100]}")

    # 清除所有实体跟踪记录
    db.query(ContestOjEntity).filter(
        ContestOjEntity.contest_id == contest_id,
    ).delete()

    # 重置账号推送状态
    db.query(ContestAccount).filter(
        ContestAccount.contest_id == contest_id
    ).update({"push_status": "pending", "pushed_at": None, "push_error": None})

    # 清除比赛的 OJ contest ID（已删除）
    contest.oj_contest_id = None
    contest.oj_warmup_id = None

    db.commit()
    return results
