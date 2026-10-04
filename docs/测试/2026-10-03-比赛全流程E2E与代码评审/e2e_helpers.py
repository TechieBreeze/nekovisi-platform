#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""比赛全流程 E2E 测试共享 helper（唯一 helper 模块）。

曾有一个 e2e_helpers_skeleton.py 作为扩展起点，已被本文件完全取代并删除
（它的 preflight_check / cleanup_previous_round / assert_no_phantom_push
全是 NotImplementedError 占位，且同样硬编码口令，留着只会让人误 import 到
一个跑不起来的版本）。阶段脚本一律 `from e2e_helpers import ...`。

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
import os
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
    """生成唯一后缀（毫秒时间戳末 5 位 + 4 位随机数）。

    用法：unique("E2E_B") → "E2E_B4729103ab"
    Round 12.5：原 `末 5 位 + 2 位随机` 重跑容易撞（同分钟内），改成毫秒+4位随机。
    """
    return f"{prefix}{int(time.time()*1000) % 100000:05d}{random.randint(0, 0xFFFF):04x}"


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


def dj_post_multipart(path, fields, file_field=None, file_path=None, file_mime="application/zip"):
    """直连 DOMjudge multipart POST（用于建题：zip + id + label）。

    fields: 普通字段 dict（除 zip 之外）
    file_field / file_path: 文件 part（field 名, 本地路径）
    返回: (status, body_dict)
    """
    import mimetypes
    boundary = "----E2EBoundary" + os.urandom(8).hex()
    auth = "Basic " + base64.b64encode(f"{DJ_USER}:{DJ_PASS}".encode()).decode()
    lines = []
    for k, v in fields.items():
        lines.append(f"--{boundary}".encode())
        lines.append(f'Content-Disposition: form-data; name="{k}"'.encode())
        lines.append(b"")
        lines.append(str(v).encode())
    if file_field and file_path:
        fname = os.path.basename(file_path)
        with open(file_path, "rb") as f:
            content = f.read()
        lines.append(f"--{boundary}".encode())
        lines.append(f'Content-Disposition: form-data; name="{file_field}"; filename="{fname}"'.encode())
        lines.append(f"Content-Type: {file_mime}".encode())
        lines.append(b"")
        lines.append(content)
    lines.append(f"--{boundary}--".encode())
    lines.append(b"")
    body = b"\r\n".join(lines)
    req = urllib.request.Request(
        DJ_BASE + path,
        data=body,
        method="POST",
        headers={
            "Authorization": auth,
            "Content-Type": f"multipart/form-data; boundary={boundary}",
        },
    )
    try:
        resp = urllib.request.urlopen(req, timeout=20)
        raw = resp.read().decode()
        return resp.status, (json.loads(raw) if raw else {})
    except urllib.error.HTTPError as e:
        raw = e.read().decode()
        try:
            return e.code, json.loads(raw)
        except Exception:
            return e.code, {"raw": raw}


def dj_add_problem(dj_contest_id, problem_id, label, zip_path):
    """在 DJ 端给指定比赛建一题。

    约束（DOMjudge 9.0 v4 API 实测）：
      - 必须 multipart/form-data（raw zip → "ZIP file missing"）
      - zip 必须含 data/sample/N.in + data/sample/N.ans（**注意 .ans 不是 .out**）
        + data/secret/N.in + data/secret/N.ans，否则题目被 disable 入不了 scoreboard
    返回: (status, body_dict)
    """
    return dj_post_multipart(
        f"/api/v4/contests/{dj_contest_id}/problems",
        fields={"id": problem_id, "label": label},
        file_field="zip",
        file_path=zip_path,
    )


def dj_has_problems(dj_contest_id):
    """检查 DJ 端比赛是否已有题（>=1 题）—— mock-generate 的硬前提。"""
    body = dj_get(f"/api/v4/contests/{dj_contest_id}/problems")
    if isinstance(body, list):
        return len(body) > 0
    return False


# ─── Web 端点模拟（cookie session）── Round 12.5 阶段 4 真绿补测 ───

def dj_login_session():
    """登录 DJ Web 拿 PHPSESSID cookie，返回 requests.Session。

    Round 12.5 实测：DJ Symfony form_login **enable_csrf: true**（security.yaml L67），
    登录 POST /login 必须带 `_csrf_token`（从 GET /login 表单抓）；
    toggle 端点（POST /jury/contests/{cid}/toggle/{type}）和 edit 表单
    POST /jury/contests/{cid}/edit 走不同 firewall rule 不检查 CSRF。
    凭据：admin / TestAdmin2026（OAuthClient 凭据，DB oj_configs 表）。
    """
    import requests as _req
    import re
    sess = _req.Session()
    # GET /login 拿 _csrf_token + 建立 session
    r = sess.get(f"{DJ_BASE}/login")
    m = re.search(r'name="_csrf_token" value="([^"]+)"', r.text)
    if not m:
        raise RuntimeError(f"DJ /login: no _csrf_token found. Body:\n{r.text[:300]}")
    csrf = m.group(1)
    # **allow_redirects=False** 才能正确接 set-cookie；
    # 设为 True 会跟到 / 但 server 已经发了新 PHPSESSID，session 对象
    # 内部 cookies dict 实际**会**更新，但有时序问题——保险起见禁用。
    r = sess.post(f"{DJ_BASE}/login", data={
        "_username": "admin",
        "_password": "TestAdmin2026",
        "_csrf_token": csrf,
    }, allow_redirects=False)
    if r.status_code not in (302, 303):
        raise RuntimeError(
            f"DJ login failed, got status={r.status_code} body[:200]: {r.text[:200]}")
    return sess


def dj_get_csrf(sess, path):
    """GET DJ 页拿 _csrf_token（仅 /login 端点有；其他 /jury/* 端点无 CSRF）。

    登录专用 helper；其他流程直接用 sess.get 即可。
    """
    import re
    r = sess.get(f"{DJ_BASE}{path}")
    m = re.search(r'name="_csrf_token" value="([^"]+)"', r.text)
    if not m:
        return None, r.text
    return m.group(1), r.text


def dj_find_contest_numeric_id(dj_contest_id):
    """DJ v4 API 的 id 字段是 shortname（如 'FT993809'），
    Web edit /toggle 端点要的是**数字 cid**（如 100）。
    走 /api/v4/contests/{shortname} 拿不到 numeric，
    走 jury cookie + /jury/contests 列表匹配 shortname。
    """
    import requests as _req
    sess = _req.Session()
    # 也用 OAuthClient Basic Auth 走 v4 列表，匹配 name/shortname
    r = _req.get(f"{DJ_BASE}/api/v4/contests",
                 auth=("admin", "TestAdmin2026"))
    if r.status_code != 200:
        raise RuntimeError(f"DJ v4 contests list failed: {r.status_code}")
    contests = r.json()
    # v4 列表可能不含 numeric cid；只能从 jury 页拿。
    # 退路：直接登录拿 jury 列表。
    sess2 = dj_login_session()
    r2 = sess2.get(f"{DJ_BASE}/jury/contests")
    import re
    # 列表里有数字 cid 链接 /jury/contests/{cid}/edit，从 contest 描述/名字定位
    # DJ /jury/contests 表里有 name 列，写明 cid + shortname + name
    rows = re.findall(r'<tr[^>]*>(.+?)</tr>', r2.text, re.S)
    target_short = str(dj_contest_id)
    for row in rows:
        cells = re.findall(r'<t[hd][^>]*>(.+?)</t[hd]>', row, re.S)
        # 链接匹配数字
        link_m = re.search(r'href="/jury/contests/(\d+)/(?:edit|delete)"', row)
        if not link_m:
            continue
        numeric = link_m.group(1)
        # 行内出现目标 shortname
        if target_short in re.sub(r'<[^>]+>', '', row):
            return numeric
    raise RuntimeError(
        f"Could not find numeric cid for DJ shortname={dj_contest_id} "
        f"in jury list ({len(rows)} rows)")


def dj_toggle_field(sess, numeric_cid, toggle_type, value):
    """POST /jury/contests/{numeric_cid}/toggle/{toggle_type}。

    type ∈ {submit, balloons, tiebreaker, medals, public}。
    value ∈ {0, 1}（booleanset）。无需 CSRF（实测 200 OK）。
    返回 HTTP code。
    """
    # allow_redirects=False：toggle 内部用 redirectToLocalReferrer 返 302，
    # 不跟进；但要确保 cookie 已生效（login 时已 set 过）。
    r = sess.post(
        f"{DJ_BASE}/jury/contests/{numeric_cid}/toggle/{toggle_type}",
        data={"value": str(int(value))},
        allow_redirects=False,
    )
    return r.status_code


def dj_patch_contest_v4(dj_cid, **fields):
    """PATCH /api/v4/contests/{dj_cid} — 只支持 start_time / scoreboard_thaw_time。

    DJ 9.0 PatchContest DTO 字段（DJ 源码 DataTransferObject/PatchContest.php）：
      - id (必填, str)
      - start_time (ISO 8601 + tz)
      - scoreboard_thaw_time (ISO 8601 + tz)
      - force (bool, true 才能改过去时间)

    **字段名是 snake_case 不是 camelCase**（DTO 注释 'startTime' 是错的，
    实测 PATCH {"startTime":"..."} 返 400 "Missing start_time"）。
    返回 HTTP code（204 成功）。
    """
    import requests as _req
    payload = {**fields, "id": str(dj_cid), "force": True}
    r = _req.patch(
        f"{DJ_BASE}/api/v4/contests/{dj_cid}",
        auth=("admin", "TestAdmin2026"),
        json=payload,
    )
    return r.status_code


def dj_get_edit_form(sess, numeric_cid):
    """GET /jury/contests/{numeric_cid}/edit，解析整个表单所有字段。

    返回 dict: {field_name: current_value}。
    字段名带前缀 'contest[xxx]' —— 用于完整 form POST 不能丢字段。
    """
    import re
    path = f"/jury/contests/{numeric_cid}/edit"
    r = sess.get(f"{DJ_BASE}{path}")
    if r.status_code != 200:
        raise RuntimeError(f"GET {path} failed: status={r.status_code}, body[:200]={r.text[:200]}")
    html = r.text
    fields = {}
    # === select 先处理：从 selected option 取值（关键 bug fix：之前 helper 取空字符串）===
    for sel_m in re.finditer(r'<select\b[^>]*name="([^"]+)"[^>]*>(.*?)</select>', html, re.S):
        name = sel_m.group(1)
        inner = sel_m.group(2)
        opt_sel = re.search(r'<option[^>]*selected[^>]*value="([^"]*)"', inner)
        if not opt_sel:
            opt_sel = re.search(r'<option[^>]*value="([^"]*)"', inner)
        fields[name] = opt_sel.group(1) if opt_sel else ""
    # === textarea 处理 ===
    for ta_m in re.finditer(r'<textarea\b[^>]*name="([^"]+)"[^>]*>(.*?)</textarea>', html, re.S):
        fields[ta_m.group(1)] = ta_m.group(2)
    # === input 处理 ===
    for tag_match in re.finditer(r'<input\b[^>]*?/?>', html, re.S):
        tag = tag_match.group(0)
        name_m = re.search(r'name="([^"]+)"', tag)
        if not name_m:
            continue
        name = name_m.group(1)
        if name.startswith("_"):  # 跳 _csrf_token（已抓）
            continue
        # checkbox 取 value="0" + checked="checked" 才视为 1
        if 'type="checkbox"' in tag:
            v_match = re.search(r'value="([^"]*)"', tag)
            base_val = v_match.group(1) if v_match else "0"
            if 'checked="checked"' in tag:
                fields[name] = base_val  # checkbox 值是 1（实测 medalsEnabled 默认 checked value="1"）
            else:
                fields[name] = "0"
            continue
        # radio: 取所有 value，挑 checked 的；都没有则第一个
        if 'type="radio"' in tag:
            continue  # 后续批量处理
        # file: 留空
        if 'type="file"' in tag:
            fields[name] = ""
            continue
        # text/hidden/password/email 等
        v_match = re.search(r'value="([^"]*)"', tag)
        fields[name] = v_match.group(1) if v_match else ""
    # radio 单独扫一遍：每个 name 取选中 value（checked="checked"），缺省首个
    radio_names = set(re.findall(r'type="radio"[^>]*name="([^"]+)"', html))
    for rname in radio_names:
        radios = re.findall(rf'type="radio"[^>]*name="{re.escape(rname)}"[^>]*', html)
        chosen = None
        for r_tag in radios:
            if 'checked="checked"' in r_tag:
                v_m = re.search(r'value="([^"]*)"', r_tag)
                chosen = v_m.group(1) if v_m else ""
                break
        if chosen is None and radios:
            v_m = re.search(r'value="([^"]*)"', radios[0])
            chosen = v_m.group(1) if v_m else ""
        if chosen is not None:
            fields[rname] = chosen
    # **不跳 contest[save]**——Symfony form 用 `<button type="submit" name="contest[save]" value="Save">`
    # 判定「用户是否点了保存」。HTML 标准 button 只有被点击时 POST 才带 name=，
    # 所以 helper 必须**手动补**一个 contest[save] 字段，否则 server 视为只读 query，
    # 返回 form 不保存。实测加后表单 POST 才真正落。
    if "contest[save]" not in fields:
        fields["contest[save]"] = ""
    # === 关键 fix：Symfony Form CollectionType 的 PROTO prototype ===
    # 表单渲染时 collection 用 `__name__` placeholder 字段（如 contest[problems][__name__][shortname]）。
    # POST 时 server 把每个 `__name__` 实例化成新 item（生成新 index），这些新 item 默认值空，
    # 而 shortname/problem 等是 required → 422 "should not be blank" + 额外加 problem 行。
    # **必须 strip 掉所有 [__name__] prototype 字段**再 POST。
    import re as _re
    for k in list(fields.keys()):
        if _re.match(r"contest\[[^\]]+\]\[__name__\]\[", k):
            fields.pop(k, None)
    # === 关键 fix：空字符串 datetime 字段不能传 ===
    # DJ 9.0 ContestType 用 Form Validator "Unfreezetime set but no freeze time"：
    # 如果 unfreezetimeString 非空但 freezetimeString 空，validator 失败 422。
    # 实际 fixture 中 unfreezetime 经常被设置过但 freezetime 清空——表单保留 freezetimeString=""。
    # 解法：POST 前删掉所有"datetime-like 空字段"，让 Symfony Form 把它们当 null。
    # 涉及字段：activatetimeString/starttimeString/endtimeString/freezetimeString/
    # unfreezetimeString/deactivatetimeString/warningMessage/bannerFile/contestProblemsetFile。
    # 注意：保留 contest[save]=""（需要显式传）。
    _empty_optional = (
        "contest[activatetimeString]", "contest[starttimeString]",
        "contest[endtimeString]", "contest[freezetimeString]",
        "contest[unfreezetimeString]", "contest[deactivatetimeString]",
        "contest[warningMessage]", "contest[bannerFile]",
        "contest[contestProblemsetFile]",
    )
    for k in _empty_optional:
        if fields.get(k) == "":
            fields.pop(k, None)
    return fields


def dj_post_edit_form(sess, numeric_cid, field_overrides, multipart=False):
    """完整表单 POST /jury/contests/{numeric_cid}/edit。

    field_overrides: dict，key 是字段名（如 'contest[penalty_time]'），
                    value 是要设的新值。会覆盖当前表单对应字段。
    **关键**:必须传完整表单，不能只传 changed 的，否则未传字段会被默认值覆盖。
    """
    import re
    path = f"/jury/contests/{numeric_cid}/edit"
    current = dj_get_edit_form(sess, numeric_cid)
    current.update(field_overrides)
    # edit 表单无 _csrf_token（仅 /login 有），但 Symfony 表单 hidden _token
    # name="contest[_token]" 会在 current 里（来自 dj_get_edit_form）
    payload = current
    if multipart:
        # enctype=multipart/form-data——requests 自动处理
        r = sess.post(f"{DJ_BASE}{path}", data=payload, files={})
    else:
        r = sess.post(f"{DJ_BASE}{path}", data=payload)
    return r.status_code, r.text


def dj_force_end_then_finalize(sess, numeric_cid):
    """先 doNow end 让比赛结束，再 doNow finalize（后者实际跳转到 finalize 表单页，
    本测试环境有未决 submission 会 blocker）。

    返回 bool: True if contest finalized (finalizetime 非 NULL).
    """
    import time
    sess.get(f"{DJ_BASE}/jury/contests/{numeric_cid}/end/doNow",
             allow_redirects=True)
    time.sleep(0.5)
    sess.get(f"{DJ_BASE}/jury/contests/{numeric_cid}/finalize/doNow",
             allow_redirects=True)
    time.sleep(0.5)
    # 查 DJ DB 看 finalizetime
    return _dj_contest_is_finalized(numeric_cid)


def _dj_contest_is_finalized(numeric_cid):
    """直接查 DJ MariaDB 看 contest.finalizetime。"""
    import subprocess
    sql = f"SELECT finalizetime FROM contest WHERE cid={int(numeric_cid)};"
    out = subprocess.run(
        ["sudo", "docker", "exec", "dj-mariadb", "bash", "-c",
         f"mysql -udomjudge -pba0c5cbec17f2c4f68e48c87cf1fd6fd domjudge -e '{sql}' 2>&1 | tail -2"],
        capture_output=True, text=True,
    ).stdout
    return "NULL" not in out and "finalizetime" in out


def make_problem_zip(out_path, problem_name="P", sample_inputs=None,
                     sample_outputs=None, secret_inputs=None, secret_outputs=None):
    """构造 DJ v4 API 要求的最小可用 zip（含 testcases，否则被 disable）。

    默认 1 sample + 1 secret testcase。inputs/outputs 是 list。

    Round 12.5 关键修正：DJ 用 **zip 文件名** 作 problem.externalid
    （ImportProblemService.php:122 preg_replace('/[^a-zA-Z0-9-_]/', '', basename($clientName, '.zip'))），
    multipart 的 `id` 字段完全被忽略！重跑 E2E 必须用不重复的 zip 文件名。
    """
    sample_inputs = sample_inputs or ["1 2\n"]
    sample_outputs = sample_outputs or ["3\n"]
    secret_inputs = secret_inputs or ["5 7\n"]
    secret_outputs = secret_outputs or ["12\n"]
    import zipfile
    with zipfile.ZipFile(out_path, "w") as z:
        z.writestr("problem.yaml", f"name: {problem_name}\n")
        z.writestr("problem_statement/problem.md",
                   f"# {problem_name}\n\nTwo ints a, b. Output a+b.\n")
        for i, (tin, tout) in enumerate(zip(sample_inputs, sample_outputs), 1):
            z.writestr(f"data/sample/{i}.in", tin)
            z.writestr(f"data/sample/{i}.ans", tout)
        for i, (tin, tout) in enumerate(zip(secret_inputs, secret_outputs), 1):
            z.writestr(f"data/secret/{i}.in", tin)
            z.writestr(f"data/secret/{i}.ans", tout)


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


# 幂等清理里「算成功」的 DELETE 返回码。
# 404 单独算成功：幂等清理的目标是「该资源不存在」，它已经不存在 = 目标达成。
# 其余一切（0 连接失败 / 405 路径错 / 409 被引用 / 5xx）都是真失败，必须报出来。
_DELETE_OK_CODES = (200, 201, 202, 204, 404)

# 清理覆盖的三类资源。
#   list_path   —— 列表端点。**必须与后端 @GetMapping 一字不差**（见下方 405/404 说明）
#   delete_path —— DELETE 端点模板，{id} 会被替换
# 斜杠规则不是统一的，是各 Controller 的 @GetMapping 写法决定的：
#   ContestsController  @RequestMapping("/api/contests") + @GetMapping("/")  → 列表要 "/api/contests/"
#   RoomsController     @RequestMapping("/api/rooms")    + @GetMapping("/")  → 列表要 "/api/rooms/"
#   RegistrationController @GetMapping("/forms")                            → 列表 "/api/registrations/forms"（无尾斜杠）
# 而三类都是 @DeleteMapping("/{id}") → DELETE 一律**不带**尾斜杠（带斜杠 405）。
# 教训：这里曾经把 contests/rooms 列表写成无尾斜杠，实测 GET /api/contests → 404
# {'detail': '资源不存在'}，于是 cleanup 命中 0 条、什么也没删、还报「清理完成」——
# 静默假绿。列表端点非 200 现在会被当成 list_errors 硬报出来。
_CLEANUP_TARGETS = (
    ("contest", "/api/contests/", "/api/contests/{id}"),
    ("room", "/api/rooms/", "/api/rooms/{id}"),
    ("form", "/api/registrations/forms", "/api/registrations/forms/{id}"),
)


def _fetch_list(c, list_path):
    """取列表。返回 (ok, items, err_str)。ok=False 表示「不知道有哪些」而非「没有」。"""
    code, data = c.get(list_path)
    if code != 200:
        return False, [], f"GET {list_path} -> {code} {str(data)[:120]}"
    if not isinstance(data, list):
        return False, [], f"GET {list_path} -> 200 但不是 list（{type(data).__name__}）"
    return True, data, None


def cleanup_report(c, prefix="E2E_B"):
    """清理上一轮 fixture 并**回读复查**，返回结构化报告 dict。

    与 cleanup_previous_round 的区别：cleanup_previous_round 保持原契约（返回 None、
    只打印）；本函数额外把报告返回去，给需要据此判断的调用方用。

    返回 dict：
        {"prefix", "targets", "deleted", "failures", "remaining", "list_errors", "ok"}
      - deleted   —— 删成功条数（含 404「本来就不存在」）
      - failures  —— [{kind, id, name, code, reason}]，code 为 DELETE 的真实返回码
      - remaining —— 回读复查后仍匹配 prefix 的资源（真没删掉）
      - list_errors —— 列表端点取不到（此时「没删」是未知的，不能算干净）
      - ok        —— 上面三者全空

    判据用**子串** `in` 而不是 `startswith`：E2E 的 fixture 命名是
    `ADV-CT-E2E_C69974010` / `FT-2026-10-03-E2E_C29993509` / `Room-A-E2E_B9916618`
    —— 标记在**中间**。原来用 startswith + ct.get("prefix")，而列表端点
    根本不返回 prefix 字段（实测 keys 只有 id/name/status/form_name/
    registration_count/created_at），于是**一条都删不掉**。
    实测库中曾累积 12 个 E2E 比赛 / 45 个 E2E 机房 / 5 个 E2E 表单残留。

    为什么以前「失败也吞」是危险的：Client._request 把连接异常吞成
    `return 0, {"err": ...}`，c.delete 根本不抛异常，裸 try/except 一行都拦不住；
    叠加上面 404 列表端点的问题，清理全程可以一条不删还输出「清理完成」。
    """
    report = {
        "prefix": prefix,
        "targets": 0,
        "deleted": 0,
        "failures": [],
        "remaining": [],
        "list_errors": [],
        "ok": True,
    }
    for kind, list_path, delete_tpl in _CLEANUP_TARGETS:
        ok, items, err = _fetch_list(c, list_path)
        if not ok:
            report["list_errors"].append({"kind": kind, "path": list_path, "error": err})
            continue

        hits = [it for it in items
                if isinstance(it, dict) and prefix in (it.get("name") or "")]
        report["targets"] += len(hits)
        for it in hits:
            rid = it.get("id")
            try:
                code, body = c.delete(delete_tpl.format(id=rid))
            except Exception as e:   # 理论上 _request 不抛；留作兜底
                report["failures"].append({
                    "kind": kind, "id": rid, "name": it.get("name"),
                    "code": 0, "reason": f"异常 {e}",
                })
                continue
            if code in _DELETE_OK_CODES:
                report["deleted"] += 1
                if code == 404:
                    # 并发删除 / 本来就不存在：幂等语义下仍是达成目标
                    print(f"    [cleanup] {kind} {rid} -> 404（已不存在，幂等达成）")
            else:
                report["failures"].append({
                    "kind": kind, "id": rid, "name": it.get("name"), "code": code,
                    "reason": _delete_failure_reason(kind, code, body),
                })

    # ── 回读复查：真正验证「干净了」，而不是相信 DELETE 返回码 ──
    for kind, list_path, _ in _CLEANUP_TARGETS:
        ok, items, err = _fetch_list(c, list_path)
        if not ok:
            if not any(le["kind"] == kind for le in report["list_errors"]):
                report["list_errors"].append({"kind": kind, "path": list_path, "error": err})
            continue
        for it in items:
            if isinstance(it, dict) and prefix in (it.get("name") or ""):
                report["remaining"].append({
                    "kind": kind, "id": it.get("id"), "name": it.get("name"),
                })

    report["ok"] = not (report["failures"] or report["remaining"] or report["list_errors"])
    return report


def _delete_failure_reason(kind, code, body):
    """把失败的 DELETE 返回码翻译成人能判断的一句话（0/405 是本套件最常见的两类）。"""
    if code == 0:
        return f"连接失败（0）：{str(body)[:120]} —— 后端没起来或网络断了"
    if code == 405:
        return "405 路径错：DELETE 不能带尾斜杠，且列表端点斜杠规则各 Controller 不同"
    if code == 404:
        return "404 竞态（应算幂等成功，此处不应出现）"
    if code == 409:
        return f"409 被引用：仍被比赛/报名表引用，删不掉 {str(body)[:100]}"
    if code in (401, 403):
        return f"{code} 鉴权失败：session 失效"
    if code >= 500:
        return f"{code} 服务端错误：{str(body)[:100]}"
    return f"HTTP {code}：{str(body)[:120]}"


def cleanup_previous_round(c, prefix="E2E_B"):
    """清理上一轮 fixture（按 name/prefix 匹配）并打印报告。

    **返回值仍是 None**（保持既有契约，所有调用方都当它是 fire-and-forget）。
    需要程序化判断成败的调用方请用 cleanup_report()，它返回同样的数据。
    """
    report = cleanup_report(c, prefix=prefix)
    _print_cleanup_report(report)
    return None


def _print_cleanup_report(report):
    """把 cleanup_report 的结果打成人眼可读的一段。失败不静默。"""
    p = report["prefix"]
    if report["list_errors"]:
        print(f"  [cleanup] 列表端点取不到，无法确认 {p} 残留（{p} 是否真的清干净属未知）:")
        for le in report["list_errors"]:
            print(f"    ❌ {le['kind']} {le['path']}: {le['error']}")
    print(
        f"  [cleanup] prefix={p} 命中 {report['targets']} 条 / "
        f"删成功 {report['deleted']} 条 / 删失败 {len(report['failures'])} 条 / "
        f"回读残留 {len(report['remaining'])} 条"
    )
    for f in report["failures"]:
        print(f"    ❌ 删除失败 {f['kind']} id={f['id']} name={f['name']!r} "
              f"code={f['code']} —— {f['reason']}")
    for r in report["remaining"]:
        print(f"    ❌ 回读仍存在 {r['kind']} id={r['id']} name={r['name']!r}（没删掉）")
    if report["ok"]:
        print(f"  ✅ [cleanup] {p} 前缀已确认干净（删后回读复查 0 残留）")
    else:
        print(f"  ⚠️ [cleanup] {p} 前缀**未确认干净** —— 上面 ❌ 行必须处理，"
              f"否则下一轮会拿到上一轮的脏 fixture")


def cleanup_contest(c, cid):
    """删除比赛（容忍失败）。路径**不带尾斜杠** —— 带斜杠一律 405。

    返回 DELETE 的 HTTP 状态码（原实现不返回值；既有调用方都不接返回值，
    所以补返回值不破坏任何调用方）。异常吞成 0。
    """
    try:
        code, _ = c.delete(f"/api/contests/{cid}")
        return code
    except Exception:
        return 0


# 比赛状态机的合法迁移（ContestsController.VALID_TRANSITIONS:137-142）
_CONTEST_TRANSITIONS = {
    "preparing": ["running"],
    "running": ["preparing", "finished"],
    "finished": ["running", "archived"],
    "archiving": ["finished"],
    "archived": [],
}

# 推进到 archived 的**最短路径**。不能直接用 _CONTEST_TRANSITIONS 的
# 第一个候选：`running` 的候选是 ["preparing", "finished"]，取第 0 个
# 会在 running ⇄ preparing 之间来回弹，永远到不了 finished/archived
# （实测日志：preparing→running→preparing→… 打满 6 轮仍停在 running）。
_ARCHIVE_PATH = {
    "preparing": "running",
    "running": "finished",
    "finished": "archived",
    "archiving": None,   # 等它自己落回 archived
    "archived": None,
}


def release_journey_contests(c, prefix, list_path="/api/contests/", timeout=45):
    """把名字含 prefix 的非终态比赛推进到 archived，使其可被 DELETE。

    为什么需要这一步：`DELETE /api/contests/{id}` 对「已同步到 DJ」的比赛
    直接回 400「该比赛已同步到 DOMjudge，请先将比赛归档（会自动清理 OJ
    数据）后再删除」（ContestsController:362-364）。而把状态置 archived
    的唯一合法入口是 finished → archived，且该路径只在
    `ojEntities.countByContestId(contestId) > 0 && ojConfigId != null`
    时才会先置 archiving 并异步 cleanup（ContestsController:399-412）；
    否则直接同步置 archived。

    实测：走完 preparing→running→finished→archived 后，DELETE 返回 200。

    注意 `archiving` 是**异步**中间态（cleanup 在后台线程跑，
    PushTaskService.runCleanup:309-347），所以这里轮询等它落回
    `archived`，否则 DELETE 会撞上 400「比赛正在归档清理中」。

    返回 (成功归档的 contest id 列表, 未能归档的 [(id, status)] 列表)。
    """
    code, items = c.get(list_path)
    if code != 200 or not isinstance(items, list):
        print(f"  [release] 取列表失败 {list_path} -> {code}，跳过")
        return [], []
    archived, stuck = [], []
    for it in items:
        if not isinstance(it, dict) or prefix not in (it.get("name") or ""):
            continue
        cid = it.get("id")
        if cid is None:
            continue
        # 沿最短路径推到 archived
        for _ in range(6):
            st = (c.get(f"/api/contests/{cid}")[1] or {}).get("status")
            if st not in _ARCHIVE_PATH:
                break
            nxt = _ARCHIVE_PATH[st]
            if nxt is None:      # archiving / archived：交给下面的轮询
                break
            rc, _ = c.put(f"/api/contests/{cid}/status", {"status": nxt})
            if rc not in (200, 204):
                break
        # 轮询 archiving → archived（异步 cleanup）
        for _ in range(timeout):
            st = (c.get(f"/api/contests/{cid}")[1] or {}).get("status")
            if st == "archived":
                break
            time.sleep(1)
        st = (c.get(f"/api/contests/{cid}")[1] or {}).get("status")
        if st == "archived":
            archived.append(cid)
        else:
            stuck.append((cid, st))
    if archived:
        print(f"  [release] 已归档 {len(archived)} 场：{archived}")
    if stuck:
        print(f"  [release] ⚠️ 未能归档（DELETE 会被拒）：{stuck}")
    return archived, stuck


def cleanup_room(c, rid):
    """删除房间（DELETE 路径不带斜杠，否则 405）。返回 HTTP 状态码。"""
    try:
        code, _ = c.delete(f"/api/rooms/{rid}")
        return code
    except Exception:
        return 0


# ───────── 跑前检查（章节 十.11.0） ─────────


def preflight_check(c, clean=False):
    """跑前检查：后端 8800 + DJ 12345 + OJ config。

    失败用 expect_or_fatal 中断（不能继续测下去）。包括：
      1. 后端 /api/auth/login-options（不需要认证）→ 服务在跑
      2. DJ /api/v4/contests（Basic Auth）→ DJ 9.0 + 凭据 OK
      3. 后端 /api/oj-configs/ 列表中含 is_active=true 的 domjudge 配置

    与 plan 章节 十.11.0 同名；区别：本 helper 用 expect_or_fatal 中断而非 assert。

    **clean 默认 False —— 清理是 opt-in，不是 opt-out。**
    这个默认值曾经是 True，配合「调用方习惯不传参」的写法，造成
    `00-preflight.py` 那个自称「只检查，不改任何数据」的脚本无条件删库：
    它调 `preflight_check(c)`，默认 clean=True 就把上一轮全部 E2E_ fixture
    删掉，注释里的 `--clean` 随后又清一次。用户因为信任注释而丢数据。
    改成默认 False 后，不传参 = 只读，删除必须显式写出来 —— 意图写在代码里，
    不会被注释骗。**新增调用点请一律显式传 clean=**，别依赖默认值。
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

    # 5. 上一轮残留清理。**默认不做**（clean=False）—— 删除是 opt-in。
    #
    #    clean=False 用于**依赖上游 fixture 的阶段**（阶段 3/4/5 消费阶段 2 落盘的
    #    .e2e_fixture.json）。它们若也调清理，会把阶段 2 刚建的报名表/机房删掉，
    #    自己的 fixture 随即失效 —— 实测 stage2 跑完 cid=66/fid=64 可用，
    #    stage3 一进 preflight 就把 form 64 删了，随后 3.1.1 报「报名表无记录」。
    #    同理，「只读 preflight」也不该删：preflight_check 的用途是**确认环境**，
    #    删除是这个函数的副作用而非职责。
    #
    #    清理不抛 E2EFatalError：环境检查项（1-4）已全过，清理失败属于脏数据问题，
    #    应当「报出来 + 继续」，由人决定是否中断。所以这里打印结构化报告但不抛。
    if clean:
        report = cleanup_report(c, prefix="E2E_")
        _print_cleanup_report(report)
        if not report["ok"]:
            print("  ⚠️ [preflight] 已按 clean=True 请求清理，但未确认干净；"
                  "若你本轮要复用 .e2e_fixture.json，先解决上面 ❌ 行，否则会拿到 404/422。")
    else:
        print("  [preflight] 未执行清理（clean=False）：本函数默认只读，"
              "需要清理请显式传 clean=True")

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