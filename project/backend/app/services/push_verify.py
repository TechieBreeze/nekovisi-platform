"""推送校验服务 — 对比本地记录和 DOMjudge 实际状态

⚠️ OJ 适配器重构待办：
本模块当前直接调用 DOMjudge API 进行校验，未来需要重构为适配器模式。
重构计划见 docs/oj-adapter-guide.md 第 6 节。

重构时应将 API 调用提取到 oj_verify_domjudge.py：
- GET /api/v4/teams         → adapter.verify_teams()
- GET /api/v4/users         → adapter.verify_users()
- GET /api/v4/organizations → adapter.verify_organizations()
- GET /api/v4/contests/{cid}/groups → adapter.verify_groups()

保留在本文件的 OJ 无关逻辑：
- 对比本地期望 vs OJ 实际状态的差异计算
- 问题报告格式化
"""

import httpx
from sqlalchemy.orm import Session

from app.models.account import OjConfig
from app.models.contest import Contest, ContestAccount
from app.models.registration import Registration, RegistrationForm
from app.services.contest_push import _slugify, _ascii_slugify


def verify_push_status(db: Session, contest_id: int, account_type: str = "contest") -> dict:
    """校验已推送账号和 DOMjudge 的一致性。

    检查项：
    1. 本地标记 pushed 但 DOMjudge 上不存在 team
    2. 本地标记 pushed 但 DOMjudge 上不存在 user
    3. team 的 group 归属是否和本地期望一致
    4. team 的 organization 是否和本地期望一致

    注意：DOMjudge API 不返回用户密码，密码一致性无法直接验证。

    Returns: {
        "total_checked": int,
        "consistent": int,
        "issues": [
            {"username": str, "display_name": str, "issue": str, "detail": str}
        ]
    }
    """
    contest = db.query(Contest).filter(Contest.id == contest_id).first()
    if not contest:
        return {
            "total_checked": 0,
            "consistent": 0,
            "issues": [{"username": "", "display_name": "", "issue": "error", "detail": "比赛不存在"}],
        }

    oj_config = db.query(OjConfig).filter(OjConfig.id == contest.oj_config_id).first()
    if not oj_config:
        return {
            "total_checked": 0,
            "consistent": 0,
            "issues": [{"username": "", "display_name": "", "issue": "error", "detail": "OJ 配置不存在"}],
        }

    # 获取已推送的账号
    query = db.query(ContestAccount).filter(
        ContestAccount.contest_id == contest_id,
        ContestAccount.push_status == "pushed",
    )
    if account_type != "all":
        query = query.filter(ContestAccount.account_type == account_type)
    pushed_accounts = query.all()

    if not pushed_accounts:
        return {"total_checked": 0, "consistent": 0, "issues": []}

    # 从 DOMjudge 批量获取 teams 和 users
    base_url = oj_config.base_url.rstrip("/")
    auth = (oj_config.username, oj_config.password)

    try:
        with httpx.Client(timeout=30) as client:
            teams_resp = client.get(f"{base_url}/api/v4/teams", auth=auth)
            users_resp = client.get(f"{base_url}/api/v4/users", auth=auth)
            orgs_resp = client.get(f"{base_url}/api/v4/organizations", auth=auth)
    except Exception as e:
        return {
            "total_checked": 0,
            "consistent": 0,
            "issues": [{"username": "", "display_name": "", "issue": "error", "detail": f"连接 DOMjudge 失败: {e}"}],
        }

    if teams_resp.status_code != 200 or users_resp.status_code != 200:
        return {
            "total_checked": 0,
            "consistent": 0,
            "issues": [{"username": "", "display_name": "", "issue": "error", "detail": "获取 DOMjudge 数据失败"}],
            "orphans": [],
        }

    # 构建查找表
    dj_teams: dict[str, dict] = {}
    for t in teams_resp.json():
        tid = t.get("id", "")
        if tid:
            dj_teams[tid] = t

    dj_users: dict[str, dict] = {}
    for u in users_resp.json():
        uname = u.get("username", "")
        if uname:
            dj_users[uname] = u

    dj_orgs: set[str] = set()
    if orgs_resp.status_code == 200:
        for o in orgs_resp.json():
            oid = o.get("id", "")
            if oid:
                dj_orgs.add(oid)

    # 获取期望的 group/org 信息
    form = db.query(RegistrationForm).filter(RegistrationForm.id == contest.form_id).first()
    form_fields = form.fields if form else []
    source_groups = form.source_groups if form else {}

    # 获取 tracked group 映射（我们的 group_id -> DOMjudge 实际 group id）
    from app.models.contest import ContestOjEntity
    tracked_group_entities = (
        db.query(ContestOjEntity)
        .filter(
            ContestOjEntity.contest_id == contest_id,
            ContestOjEntity.entity_type == "group",
        )
        .all()
    )
    # entity_id 格式为 "oj_cid:group_id"，entity_name 是 DOMjudge 的实际 id（如 dj-6）
    group_id_map = {e.entity_id: e.entity_name for e in tracked_group_entities}


    issues: list[dict] = []
    consistent = 0

    for account in pushed_accounts:
        username = account.username
        problems: list[str] = []

        # 检查 team 是否存在（team id == username）
        if username not in dj_teams:
            problems.append("team 不存在于 DOMjudge")
        else:
            team = dj_teams[username]

            # 检查 group 和 org 归属
            if account.registration_id:
                reg = db.query(Registration).filter(Registration.id == account.registration_id).first()
                if reg:
                    # 期望的 group
                    group_value = source_groups.get(reg.source, "")
                    if group_value:
                        our_group_id = f"{contest.prefix}{_slugify(group_value)}"
                        # tracked_key 格式: account_type:group_id
                        acc_type = account.account_type or "contest"
                        tracked_key = f"{acc_type}:{our_group_id}"
                        raw_entity_name = group_id_map.get(tracked_key, our_group_id)
                        # entity_name 格式: "actual_group_id|categoryid"，取 | 前的部分
                        expected_dj_group = raw_entity_name.split("|")[0] if raw_entity_name else our_group_id
                        actual_groups = team.get("group_ids", [])
                        if expected_dj_group not in actual_groups:
                            problems.append(
                                f"group 不一致（期望 {expected_dj_group}，实际 {actual_groups}）"
                            )

                    # 期望的 org
                    if reg.data:
                        school = ""
                        for field in form_fields:
                            if field.get("label") == "学校" or field.get("key") == "学校":
                                school = str(reg.data.get(field["key"], ""))
                                break
                        if school:
                            expected_org_id = f"{contest.prefix}{_slugify(school)}"
                            # 检查 org 是否存在于 DOMjudge
                            if expected_org_id not in dj_orgs:
                                problems.append(f"organization 不存在于 DOMjudge（{expected_org_id}）")
                            else:
                                actual_org = team.get("organization_id", "")
                                if actual_org != expected_org_id:
                                    problems.append(
                                        f"organization 不一致（期望 {expected_org_id}，实际 {actual_org}）"
                                    )

        # 检查 user 是否存在
        if username not in dj_users:
            problems.append("user 不存在于 DOMjudge")

        if problems:
            issues.append({
                "username": username,
                "display_name": account.display_name,
                "issue": "; ".join(problems),
                "detail": "",
            })
        else:
            consistent += 1

    # --- 检测孤儿 team：DOMjudge 上有该比赛前缀的 team 但本地没有记录 ---
    all_accounts = (
        db.query(ContestAccount.username)
        .filter(ContestAccount.contest_id == contest_id)
        .all()
    )
    all_local_usernames = {a[0] for a in all_accounts}

    orphans = []
    for team_id, team_data in dj_teams.items():
        if team_id in ("domjudge", "exteam"):
            continue
        if team_id.startswith(contest.prefix) and team_id not in all_local_usernames:
            orphans.append({
                "username": team_id,
                "display_name": team_data.get("name", ""),
                "issue": "孤儿 team：DOMjudge 上存在但本地无记录",
                "detail": "orphan_team",
            })

    # --- 检测孤儿 organization：有比赛前缀但本地不需要的 ---
    from app.services.contest_push import _compute_expected_orgs, _compute_expected_groups
    expected_orgs = _compute_expected_orgs(db, contest, form_fields)
    for org_id in dj_orgs:
        if org_id.startswith(contest.prefix) and org_id not in expected_orgs:
            orphans.append({
                "username": org_id,
                "display_name": f"Organization: {org_id}",
                "issue": "孤儿 organization：DOMjudge 上存在但本地不需要",
                "detail": "orphan_org",
            })

    # --- 检查 organization 名称一致性 + auto-create 检测 ---
    if orgs_resp.status_code == 200:
        dj_orgs_data = {o["id"]: o for o in orgs_resp.json()}
        for org_id, expected_name in expected_orgs.items():
            if org_id in dj_orgs_data:
                actual_name = dj_orgs_data[org_id].get("name", "")
                if actual_name != expected_name:
                    # 特别标记 auto-create 问题
                    detail_type = "org_name_mismatch"
                    if "auto-create during import" in actual_name:
                        detail_type = "auto_created_org"
                    issues.append({
                        "username": org_id,
                        "display_name": f"Organization: {expected_name}",
                        "issue": f"organization 名称不一致（期望「{expected_name}」，实际「{actual_name}」）",
                        "detail": detail_type,
                    })

        # 检测所有带 "auto-create during import" 后缀的 organization（可能不在 expected 中）
        for org_id, org_data in dj_orgs_data.items():
            org_name = org_data.get("name", "")
            if "auto-create during import" in org_name and org_id.startswith(contest.prefix):
                if org_id not in expected_orgs:
                    orphans.append({
                        "username": org_id,
                        "display_name": f"Organization: {org_name}",
                        "issue": f"auto-create 垃圾数据：DOMjudge 自动创建的 organization（{org_name}）",
                        "detail": "auto_created_org",
                    })

    # --- 检测孤儿 group 和空 group ---
    expected_groups = _compute_expected_groups(db, contest)
    # 期望的 external id 格式: {prefix}-{type}-{slug}
    expected_ext_ids = set()
    for gname in expected_groups.values():
        expected_ext_ids.add(f"{contest.prefix}-contest-{_ascii_slugify(gname)}")
        expected_ext_ids.add(f"{contest.prefix}-warmup-{_ascii_slugify(gname)}")

    # 统计每个 group 有多少 team（从已获取的 dj_teams 中计算）
    group_team_count: dict[str, int] = {}
    for team_data in dj_teams.values():
        for gid in team_data.get("group_ids", []):
            group_team_count[gid] = group_team_count.get(gid, 0) + 1

    oj_cid_contest = contest.oj_contest_id or contest.prefix
    oj_cid_warmup = contest.oj_warmup_id or f"{contest.prefix}-warmup"

    for cid in [oj_cid_contest, oj_cid_warmup]:
        if not cid:
            continue
        try:
            with httpx.Client(timeout=10) as gc:
                gresp = gc.get(f"{base_url}/api/v4/contests/{cid}/groups", auth=auth)
                if gresp.status_code == 200:
                    for g in gresp.json():
                        g_id = g.get("id", "")
                        g_name = g.get("name", "")
                        # 检测 auto-create 垃圾数据
                        if "auto-create during import" in g_name:
                            orphans.append({
                                "username": f"{cid}/{g_id}",
                                "display_name": f"Group: {g_name} ({g_id})",
                                "issue": f"auto-create 垃圾数据：DOMjudge 自动创建的 group（{g_name}）",
                                "detail": "auto_created_group",
                            })
                            continue
                        # 检查是否是我们的 group（external id 以比赛前缀开头）
                        if g_id.startswith(f"{contest.prefix}-"):
                            if g_id not in expected_ext_ids:
                                orphans.append({
                                    "username": f"{cid}/{g_id}",
                                    "display_name": f"Group: {g_name} ({g_id})",
                                    "issue": "孤儿 group：DOMjudge 上存在但本地不需要",
                                    "detail": "orphan_group",
                                })
                            elif group_team_count.get(g_id, 0) == 0:
                                # group 存在但没有任何 team 属于它
                                orphans.append({
                                    "username": f"{cid}/{g_id}",
                                    "display_name": f"Group: {g_name} ({g_id})",
                                    "issue": "空 group：没有任何 team 属于该分组，建议清理",
                                    "detail": "empty_group",
                                })
        except Exception:
            pass

    # --- 检查 contest 的 teamCategories 是否正确设置（通过 Web 编辑页面）---
    from app.services.domjudge_web import DomjudgeWebClient

    try:
        from app.services.domjudge_web import get_web_client
        wc = get_web_client(oj_config.id, oj_config.base_url, oj_config.username, oj_config.password)
    except Exception:
        wc = None

    if wc:
        try:
            for check_type, check_cid in [("contest", oj_cid_contest), ("warmup", oj_cid_warmup)]:
                if not check_cid:
                    continue
                if account_type != "all" and account_type != check_type:
                    continue

                # 从 DOMjudge API 查询该 contest 下属于当前 type 的 group 的 categoryid
                expected_ext_prefix = f"{contest.prefix}-{check_type}-"
                expected_cat_ids: set[str] = set()
                try:
                    with httpx.Client(timeout=10) as c:
                        gresp = c.get(f"{base_url}/api/v4/contests/{check_cid}/groups", auth=auth)
                        if gresp.status_code == 200:
                            for g in gresp.json():
                                if g.get("id", "").startswith(expected_ext_prefix):
                                    cat_id = g.get("categoryid")
                                    if cat_id:
                                        expected_cat_ids.add(str(cat_id))
                except Exception:
                    continue

                if not expected_cat_ids:
                    # group 还没创建，报缺失
                    if len(expected_groups) > 0:
                        issues.append({
                            "username": check_cid,
                            "display_name": f"Contest: {check_cid}",
                            "issue": f"{check_type} 比赛的分组未创建（期望 {len(expected_groups)} 个）",
                            "detail": "missing_team_categories",
                        })
                    continue

                # 获取比赛的内部数字 cid
                try:
                    with httpx.Client(timeout=10) as c:
                        resp = c.get(f"{base_url}/api/v4/contests/{check_cid}", auth=auth)
                        if resp.status_code != 200:
                            continue
                        contest_numeric_cid = resp.json().get("cid")
                        if not contest_numeric_cid:
                            continue
                except Exception:
                    continue

                # 切换到目标 contest 并获取编辑页面
                wc._ensure_login()
                wc.client.get(f"{oj_config.base_url}/jury/change-contest/{contest_numeric_cid}")
                page = wc.client.get(f"{oj_config.base_url}/jury/contests/{contest_numeric_cid}/edit")
                if page.status_code != 200:
                    continue

                # 从 teamCategories select 中提取 selected 的 option value
                import re as _re
                sel_match = _re.search(
                    r'<select[^>]*name="contest\[teamCategories\]\[\]"[^>]*>(.*?)</select>',
                    page.text, _re.DOTALL
                )
                if not sel_match:
                    continue

                selected_values = set(_re.findall(
                    r'<option value="(\d+)" selected="selected">', sel_match.group(1)
                ))

                # 检查：期望的 categoryid 是否都在 selected 中
                missing_ids = expected_cat_ids - selected_values
                if missing_ids:
                    issues.append({
                        "username": check_cid,
                        "display_name": f"Contest: {check_cid}",
                        "issue": f"{check_type} 比赛的 team categories 未包含所有期望分组（缺少 {len(missing_ids)} 个）",
                        "detail": "missing_team_categories",
                    })

                # 检查：是否选中了另一个 type 的 group
                other_type = "warmup" if check_type == "contest" else "contest"
                other_ext_prefix = f"{contest.prefix}-{other_type}-"
                other_cat_ids: set[str] = set()
                try:
                    with httpx.Client(timeout=10) as c:
                        gresp = c.get(f"{base_url}/api/v4/contests/{check_cid}/groups", auth=auth)
                        if gresp.status_code == 200:
                            for g in gresp.json():
                                if g.get("id", "").startswith(other_ext_prefix):
                                    cat_id = g.get("categoryid")
                                    if cat_id:
                                        other_cat_ids.add(str(cat_id))
                except Exception:
                    pass

                wrong_ids = selected_values & other_cat_ids
                if wrong_ids:
                    issues.append({
                        "username": check_cid,
                        "display_name": f"Contest: {check_cid}",
                        "issue": f"{check_type} 比赛的 team categories 包含了 {other_type} 的分组（{len(wrong_ids)} 个）",
                        "detail": "wrong_team_categories",
                    })
        except Exception:
            pass

    return {
        "total_checked": len(pushed_accounts),
        "consistent": consistent,
        "issues": issues,
        "orphans": orphans,
    }
