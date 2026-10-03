#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""比赛全流程 E2E 测试共享 helper（基于 e2e_helpers_skeleton.py 扩展完整版）。

子代理 B 在 skeleton 上把 NotImplementedError 替换为真实实现；新增函数见下方。

设计原则（计划文档 章节 一/二/十/十一）：
  - 真链路优先：DOMjudge 走真 9.0（admin / TestAdmin2026）
  - Python 3 stdlib only（不要 import requests）
  - fixture 用 unique("E2E_B") / unique("E2E_C2") 等后缀隔离
  - 致命错误用 expect_or_fatal（中断后续断言），普通失败用 expect（计数但不中断）
  - 所有断言都标"防什么 bug"（detail 段）

约定：
  - BASE / DJ_BASE / *_USER / *_PASS 常量在模块顶部
  - Client() 自带 cookie 管理，复用同一会话
  - PASS / FAIL 全局计数；CURRENT_TEST 跟踪当前用例编号
"""
import base64
import http.cookiejar
import json
import random
import time
import urllib.error
import urllib.parse
import urllib.request

# ───────── 模块常量（计划文档 章节 十.0.0） ─────────

BASE = "http://127.0.0.1:8800"
DJ_BASE = "http://127.0.0.1:12345"
# 后端 admin（contesthelper）
USERNAME = "admin"
PASSWORD = "contesthelper-admin-2026"
# DOMjudge admin（容器内 base_url=http://172.18.0.1:12345）
DJ_USER = "admin"
DJ_PASS = "TestAdmin2026"

# ───────── 全局断言计数 ─────────

PASS = 0
FAIL = 0
SKIP = [0]   # 未实现/不适用的用例数（见 skip()）
CURRENT_TEST = [None]


# ───────── 致命错误类型 ─────────


class E2EFatalError(Exception):
    """expect_or_fatal() 失败时抛出的异常；中断后续断言。"""


# ───────── 基础日志 / 断言工具 ─────────


def _log(stage, msg):
    print(f"  [{stage}] {msg}")


def expect(cond, name, detail=""):
    """软断言：失败计数但不中断后续用例。"""
    global PASS, FAIL
    test = CURRENT_TEST[0] or "?"
    if cond:
        PASS += 1
        print(f"  ✅ [{test}] {name}  {detail}")
    else:
        FAIL += 1
        print(f"  ❌ [{test}] {name}  {detail}")


def expect_or_fatal(cond, name, detail=""):
    """硬断言：失败时抛 E2EFatalError，中断后续断言（用于"服务不可达"等致命错误）。

    用于 plan 章节 十.11.2 "严格出错保护"。
    """
    if not cond:
        print(f"  ❌ FATAL [{name}]  {detail}")
        raise E2EFatalError(f"❌ [{name}] {detail}")
    print(f"  ✅ [{name}]  {detail}")


def skip(name, reason=""):
    """显式标记「未实现/不适用」—— 不计入 PASS 也不计入 FAIL。

    为什么不复用 expect(True, ...)：那会**计入 PASS**，让 11 个只有 TODO 注释
    的用例在汇总里显示为通过，正是我们要消灭的假绿。跳过项单独计数，
    汇报时一眼能看出「多少是真跑过、多少是没实现的」。
    """
    global SKIP
    SKIP[0] += 1
    print(f"  ⏭️ [SKIP] [{name}]  {reason}")


def setup_test(name):
    CURRENT_TEST[0] = name
    print(f"\n=== {name} ===")


def section(name):
    print(f"\n----- {name} -----")


def unique(prefix="PFX"):
    """生成唯一后缀（毫秒时间戳末 5 位 + 2 位随机数）。

    用法：unique("E2E_B") → "E2E_B4729103"
    """
    return f"{prefix}{int(time.time()) % 100000:05d}{random.randint(0, 99):02d}"


# ───────── HTTP 客户端（带 cookie 管理） ─────────


class Client:
    """共享 HTTP client（带 cookie 管理）。"""

    def __init__(self, base=BASE):
        self.base = base
        self.cookies = http.cookiejar.CookieJar()
        self.opener = urllib.request.build_opener(
            urllib.request.HTTPCookieProcessor(self.cookies)
        )

    def _request(self, method, path, body=None, params=None, timeout=60):
        url = self.base + path
        if params:
            url += "?" + urllib.parse.urlencode(params)
        data = json.dumps(body).encode() if body is not None else None
        req = urllib.request.Request(
            url,
            data=data,
            method=method,
            headers={"Content-Type": "application/json"} if data else {},
        )
        try:
            resp = self.opener.open(req, timeout=timeout)
            raw = resp.read().decode()
            return resp.status, (json.loads(raw) if raw else {})
        except urllib.error.HTTPError as e:
            raw = e.read().decode()
            try:
                return e.code, json.loads(raw)
            except Exception:
                return e.code, {"raw": raw}
        except Exception as e:
            return 0, {"err": str(e)}

    def get(self, path, **kw):
        return self._request("GET", path, **kw)

    def get_binary(self, path, **kw):
        """GET 二进制响应（xlsx / xcpcio 导出等），返回 (status, bytes)。

        为什么需要单独方法：_request 走 `resp.read().decode()` + json.loads，
        遇到 .xlsx（PK\x03\x04 开头）会抛
        `'utf-8' codec can't decode byte 0xb5 in position 49`，
        表现为「export 报错」—— 但其实是**测试客户端不支持二进制**，
        不是后端 bug。（我一度误判成 DomjudgeClient 的编码问题，
        改完发现 DJ 返回的是合法 UTF-8，才定位到这里。）
        """
        url = self.base + path
        req = urllib.request.Request(url, method="GET")
        try:
            resp = self.opener.open(req, timeout=kw.get("timeout", 60))
            return resp.status, resp.read()
        except urllib.error.HTTPError as e:
            return e.code, e.read()

    def post(self, path, body=None, **kw):
        return self._request("POST", path, body=body, **kw)

    def put(self, path, body=None, **kw):
        return self._request("PUT", path, body=body, **kw)

    def patch(self, path, body=None, **kw):
        return self._request("PATCH", path, body=body, **kw)

    def post_binary(self, path, body=None, **kw):
        """POST 并按二进制读取响应（scoreboard/export 返回 .xlsx）。"""
        url = self.base + path
        data = json.dumps(body).encode() if body is not None else None
        req = urllib.request.Request(url, data=data, method="POST",
                                     headers={"Content-Type": "application/json"} if data else {})
        try:
            resp = self.opener.open(req, timeout=kw.get("timeout", 60))
            return resp.status, resp.read()
        except urllib.error.HTTPError as e:
            return e.code, e.read()

    def delete(self, path, **kw):
        return self._request("DELETE", path, **kw)


def login():
    """登录后端，返回带 cookie 的 Client。"""
    c = Client()
    code, _ = c.post("/api/auth/login", {"username": USERNAME, "password": PASSWORD})
    assert code == 200, f"登录失败 {code}"
    return c


# ───────── DOMjudge 直连（Basic Auth） ─────────


def _dj_request(method, path, timeout=15):
    """DOMjudge 底层请求：返回 (status, body_dict) 或 (status, {'raw': text})。"""
    auth = "Basic " + base64.b64encode(f"{DJ_USER}:{DJ_PASS}".encode()).decode()
    req = urllib.request.Request(
        DJ_BASE + path,
        method=method,
        headers={"Authorization": auth},
    )
    try:
        resp = urllib.request.urlopen(req, timeout=timeout)
        raw = resp.read().decode()
        return resp.status, (json.loads(raw) if raw else {})
    except urllib.error.HTTPError as e:
        raw = e.read().decode()
        try:
            return e.code, json.loads(raw)
        except Exception:
            return e.code, {"raw": raw}
    except Exception as e:
        return 0, {"err": str(e)}


def dj_get(path):
    """直连 DOMjudge GET（用于读取数据 / 验证同步）。

    注意：DJ /api/v4/contests/{cid}/teams 404 → 用 /api/v4/teams 全局 + 按 id 前缀过滤。
    """
    code, body = _dj_request("GET", path)
    return body


def dj_delete(path):
    """直连 DOMjudge DELETE，返回是否成功。"""
    code, _ = _dj_request("DELETE", path)
    return 200 <= code < 300


def dj_team_exists(username):
    """直查 DJ 端是否有名为 username 的 team（用于跨系统对账）。

    实现：DJ /api/v4/teams 是全局列表，按 name/display_name 精确匹配。
    返回 True / False。
    """
    try:
        teams = dj_get("/api/v4/teams")
    except Exception:
        return False
    if not isinstance(teams, list):
        return False
    return any(
        t.get("name") == username or t.get("display_name") == username
        for t in teams
    )


def dj_user_exists(user_id):
    """直查 DJ 端 /api/v4/users/{id}；404 / 不存在返回 False。

    防 uoj-backdoor：abandon 后必须 user 也清（不是只清 team）。
    """
    code, _ = _dj_request("GET", f"/api/v4/users/{user_id}")
    return code == 200


def count_dj_teams_with_username(username):
    """DJ 端 teams 中同一 username 的出现次数（应 ≤ 1；>1 = 重复创建 bug）。

    防 Round 4 修复后的潜在回归：同一账号重复推送不应创建多个 DJ team。
    """
    try:
        teams = dj_get("/api/v4/teams")
    except Exception:
        return 0
    if not isinstance(teams, list):
        return 0
    return sum(
        1
        for t in teams
        if t.get("name") == username or t.get("display_name") == username
    )


# ───────── 通用轮询 ─────────


def wait_until(predicate, timeout=60, interval=1, desc="condition"):
    """轮询等到 predicate() 为 True。返回 True/False。"""
    deadline = time.time() + timeout
    while time.time() < deadline:
        if predicate():
            return True
        time.sleep(interval)
    print(f"  ⚠️ timeout waiting for {desc}")
    return False


def wait_for_push_complete(c, cid, account_type="all", timeout=60):
    """轮询 push-status 直到 status==completed；返回最终 status dict（可能 timeout）。

    防 Fake poll（status=completed 不等于全部成功）：返回后调用方需检查
    status["failed"] == 0 && status["errors"] == []，并配合 assert_no_phantom_push
    对账 DJ 端 teams 数（计划章节 十一.3.1）。

    实现：DJ push 是异步任务，预期 5-15s 完成；timeout 默认 60s 应对 DJ 慢场景。
    """
    deadline = time.time() + timeout
    last = None
    while time.time() < deadline:
        code, body = c.get(
            f"/api/contests/{cid}/push-status",
            params={"account_type": account_type},
        )
        if code == 200 and isinstance(body, dict):
            last = body
            status = body.get("status") or body.get("push_status")
            if status in ("completed", "failed", "error"):
                return body
        time.sleep(1)
    return last or {}


# ───────── 账号对账（章节 十一.3 / 十五.2） ─────────


def count_accounts_by_status(c, cid, account_type=None):
    """按 status 分组统计本地账号数；返回 {status: count}。

    account_type 可选（contest / warmup）；None 时不过滤。
    容错：调用失败时返回空 dict。
    """
    params = {}
    if account_type:
        params["account_type"] = account_type
    code, accounts = c.get(f"/api/contests/{cid}/accounts", params=params)
    out = {}
    if code == 200 and isinstance(accounts, list):
        for a in accounts:
            # 后端响应字段名是 push_status（不是 status）—— 兼容两种
            s = a.get("status") or a.get("push_status") or "unknown"
            out[s] = out.get(s, 0) + 1
    return out


def assert_no_phantom_push(c, cid, account_type="contest"):
    """对账：本地 success == DJ 端 teams 数（防 Round 8 假成功 D2）。

    必须配合 wait_for_push_complete 之后调用：
      ps = wait_for_push_complete(c, cid)
      assert_no_phantom_push(c, cid)

    实现：用 push-status.success vs DJ /api/v4/teams 全局计数。
    若 oj_contest_id 为空（如比赛未同步）→ 跳过 DJ 对账，仅本地核 status。
    失败时 raise E2EFatalError（不可恢复，必须修）。
    """
    code, ps = c.get(
        f"/api/contests/{cid}/push-status",
        params={"account_type": account_type},
    )
    if code != 200 or not isinstance(ps, dict):
        raise E2EFatalError(f"push-status 取不到：code={code}")
    local_success = ps.get("success", 0)
    local_failed = ps.get("failed", 0)
    local_errors = ps.get("errors", []) or []
    oj_cid = ps.get("oj_contest_id")
    if not oj_cid:
        # 比赛未同步到 DJ（如 prepare 状态）；本地对账但跳过 DJ 端
        print(
            f"  ⚠️ [assert_no_phantom_push] oj_contest_id 为空，跳过 DJ 对账 "
            f"(local_success={local_success} failed={local_failed})"
        )
        return
    # DJ /api/v4/teams 全局；不计 warmup（account_type='warmup' 时走对应 oj_warmup_id）
    teams = dj_get("/api/v4/teams")
    dj_count = len(teams) if isinstance(teams, list) else 0
    if local_success != dj_count:
        raise E2EFatalError(
            f"Phantom push: 本地 success={local_success} != DJ teams={dj_count}（防 Round 8 D2）"
        )
    print(
        f"  ✅ [assert_no_phantom_push] 本地 success={local_success} == DJ teams={dj_count} "
        f"failed={local_failed} errors={len(local_errors)}"
    )


def assert_username_stable(before, after):
    """重推前/后账号 username 集合对比（防"赛中加塞重新 generate 改了 username"）。

    before / after 都是 List[dict]（每条含 'username' 键）。
    原账号 username 不变 → 集合相等（after ⊇ before）。
    失败时 raise E2EFatalError（业务核心不变量破坏）。
    """
    before_set = {a.get("username") for a in before if isinstance(a, dict)}
    after_set = {a.get("username") for a in after if isinstance(a, dict)}
    missing = before_set - after_set
    if missing:
        raise E2EFatalError(
            f"username 不稳定：{len(missing)} 个原账号 username 消失 "
            f"（防赛中加塞覆盖原账号）"
        )
    print(
        f"  ✅ [assert_username_stable] 原 {len(before_set)} 个 username 全部仍在 "
        f"(after 总 {len(after_set)} 个)"
    )


# ───────── 资源清理（章节 十.11.1） ─────────


def cleanup_previous_round(c, prefix="E2E_B"):
    """清理上一轮 fixture（按 name/prefix 匹配）。幂等：失败也吞。

    覆盖：contests / rooms / registration forms 三类。DJ 端资源不清理（DJ 接口控制权
    不在本环境，且 DJ 端支持按 prefix 过滤；本脚本用 unique 后缀保证不重复创建同名）。

    注意：
      - **所有 DELETE 都不带尾斜杠**（带斜杠一律 405，Spring 路径匹配不兼容）
      - archived 比赛实际**可以**删（实测 200），所以不需要特殊处理

    判据用**子串** `in` 而不是 `startswith`：E2E 的 fixture 命名是
    `ADV-CT-E2E_C69974010` / `FT-2026-10-03-E2E_C29993509` / `Room-A-E2E_B9916618`
    —— 标记在**中间**。原来用 startswith + ct.get("prefix")，而列表端点
    根本不返回 prefix 字段（实测 keys 只有 id/name/status/form_name/
    registration_count/created_at），于是**一条都删不掉**。
    实测库中曾累积 12 个 E2E 比赛 / 45 个 E2E 机房 / 5 个 E2E 表单残留。
    这也是 2.E.1 那个「srcC 取不到数」bug 的同一根因（上一轮 DJ 资源被
    上一轮 cleanup 删光，本地却压根没清干净）。
    """
    # 1. 比赛
    code, contests = c.get("/api/contests")
    if code == 200 and isinstance(contests, list):
        for ct in contests:
            if prefix in ct.get("name", ""):
                try:
                    c.delete(f"/api/contests/{ct['id']}")
                except Exception:
                    pass
    # 2. 房间
    code, rooms = c.get("/api/rooms")
    if code == 200 and isinstance(rooms, list):
        for rm in rooms:
            if prefix in rm.get("name", ""):
                try:
                    c.delete(f"/api/rooms/{rm['id']}")
                except Exception:
                    pass
    # 3. 报名表
    code, forms = c.get("/api/registrations/forms")
    if code == 200 and isinstance(forms, list):
        for fm in forms:
            if prefix in fm.get("name", ""):
                try:
                    c.delete(f"/api/registrations/forms/{fm['id']}")
                except Exception:
                    pass


def cleanup_contest(c, cid):
    """删除比赛（容忍失败）。路径**不带尾斜杠** —— 带斜杠一律 405。"""
    try:
        c.delete(f"/api/contests/{cid}")
    except Exception:
        pass


def cleanup_room(c, rid):
    """删除房间（注意 DELETE 路径不带斜杠，否则 405）。"""
    try:
        c.delete(f"/api/rooms/{rid}")
    except Exception:
        pass


# ───────── 跑前检查（章节 十.11.0） ─────────


def preflight_check(c, clean=True):
    """跑前检查：后端 8800 + DJ 12345 + OJ config。

    失败用 expect_or_fatal 中断（不能继续测下去）。包括：
      1. 后端 /api/auth/login-options（不需要认证）→ 服务在跑
      2. DJ /api/v4/contests（Basic Auth）→ DJ 9.0 + 凭据 OK
      3. 后端 /api/oj-configs/ 列表中含 is_active=true 的 domjudge 配置

    与 plan 章节 十.11.0 同名；区别：本 helper 用 expect_or_fatal 中断而非 assert。
    """
    # 1. 后端可达
    #    注意：plan 章节 十 的示例写的是 assert status_code == 200，但实际部署里
    #    /api/auth/login-options 返回 **401**（该端点本身要会话鉴权，探活不豁免）。
    #    401 同样是"服务在跑且鉴权生效"的证据，所以 200/401 都算可达。
    #    若这里还按 plan 写 200，preflight 会在环境完全正常时报 FATAL。
    try:
        urllib.request.urlopen(f"{BASE}/api/auth/login-options", timeout=10)
        back_status = 200
    except urllib.error.HTTPError as e:
        back_status = e.code
    except Exception as e:
        back_status = f"ERR {e}"
    back_ok = back_status in (200, 401)
    expect_or_fatal(back_ok, "preflight 后端可达", f"BASE={BASE} status={back_status}")

    # 2. DJ 可达 + 凭据 OK（GET /api/v4/contests 返回 200 即 admin 通过 Symfony 鉴权）
    try:
        auth = "Basic " + base64.b64encode(f"{DJ_USER}:{DJ_PASS}".encode()).decode()
        req = urllib.request.Request(
            f"{DJ_BASE}/api/v4/contests", headers={"Authorization": auth}
        )
        resp = urllib.request.urlopen(req, timeout=10)
        dj_ok = resp.status == 200
    except Exception as e:
        dj_ok = False
        print(f"  [preflight] DJ 异常：{e}")
    expect_or_fatal(dj_ok, "preflight DJ 可达 + 凭据 OK", f"DJ_BASE={DJ_BASE}")

    # 3. OJ 配置含 active 的 domjudge 项（否则 push-to-oj 会失败）
    code, oj_configs = c.get("/api/oj-configs/")
    if not isinstance(oj_configs, list):
        oj_configs = []
    has_active_dj = any(
        isinstance(cfg, dict)
        and cfg.get("is_active")
        and (cfg.get("oj_type") or "").lower() == "domjudge"
        and cfg.get("base_url")
        for cfg in oj_configs
    )
    expect_or_fatal(
        has_active_dj,
        "preflight OJ config (active domjudge)",
        f"oj_configs={len(oj_configs)}, has_active_dj={has_active_dj}",
    )

    # 4. DJ 的 users / organizations 端点必须各自 200。
    #    为什么这条必须有：PushVerifyService.verifyPushStatus 同时读 teams + users +
    #    organizations，任一非 200 就整条走 errorResult → E2E 拿到 1 条 issue。
    #    而「删 contest/team 不级联删 user」会让 DJ /api/v4/users 在孤儿 user 累积到
    #    一定量后整体 500（本次实测：20 个孤儿 user → verify-push 报
    #    「获取 DOMjudge 数据失败」）。这跟被测代码无关，纯环境脏数据，
    #    但会让 5 个阶段的验证全部变红 —— 所以必须在 preflight 就拦下。
    dj_health = {}
    # teams 必须在列：PushVerifyService:137 的致命判据是
    # `if (teamsResp.statusCode() != 200 || usersResp.statusCode() != 200)`
    # —— teams 不查就等于漏掉了最关键的那个端点。
    for ep in ("users", "organizations", "teams"):
        try:
            auth = "Basic " + base64.b64encode(f"{DJ_USER}:{DJ_PASS}".encode()).decode()
            req = urllib.request.Request(
                f"{DJ_BASE}/api/v4/{ep}", headers={"Authorization": auth}
            )
            resp = urllib.request.urlopen(req, timeout=15)
            dj_health[ep] = resp.status
        except Exception as e:
            dj_health[ep] = f"ERR {e}"
    expect_or_fatal(
        all(v == 200 for v in dj_health.values()),
        "preflight DJ users+organizations 端点健康",
        f"{dj_health}（若 500：DJ 库里有孤儿 user，需走 web delete 清理，勿用 SQL）",
    )

    # 5. 上一轮残留清理（幂等）。只清本套件自己的前缀，不碰你已有的业务数据。
    #
    #    clean=False 用于**依赖上游 fixture 的阶段**（阶段 3/4 消费阶段 2 落盘的
    #    .e2e_fixture.json）。它们若也调清理，会把阶段 2 刚建的报名表/机房删掉，
    #    自己的 fixture 随即失效 —— 实测 stage2 跑完 cid=66/fid=64 可用，
    #    stage3 一进 preflight 就把 form 64 删了，随后 3.1.1 报「报名表无记录」。
    if clean:
        try:
            cleanup_previous_round(c, prefix="E2E_")
        except Exception as e:
            print(f"  [preflight] 清理上一轮残留异常（不中断）：{e}")
    else:
        print("  [preflight] 跳过残留清理（clean=False，保留上游 fixture）")

    print(f"  ✅ [preflight OK] 后端 + DJ + OJ config + DJ 端点健康 全部就绪")


# ───────── 汇总 ─────────


def print_summary(stage_name=None):
    """打印 PASS/FAIL 总数；返回 FAIL 数（用于 main() 决定退出码）。

    stage_name 可选（None 时输出"汇总"）。
    """
    global PASS, FAIL
    label = stage_name or "汇总"
    skipped = f" skip={SKIP[0]}" if SKIP[0] else ""
    print(f"\n===== {label} 结果: pass={PASS} fail={FAIL}{skipped} =====")
    if SKIP[0]:
        print(f"  （{SKIP[0]} 项标记为未实现/不适用，未计入 pass）")
    return FAIL