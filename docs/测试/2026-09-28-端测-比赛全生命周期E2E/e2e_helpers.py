#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""比赛全生命周期 E2E 测试共享 helper。
- login / logout
- HTTP 调用封装（GET/POST/PUT/PATCH/DELETE）
- 断言工具
- DJ 直连（取成绩/队伍）
"""
import http.cookiejar
import json
import sys
import time
import urllib.request
import urllib.error
import urllib.parse
import base64

BASE = "http://127.0.0.1:8800"
DJ_BASE = "http://127.0.0.1:12345"
USERNAME = "admin"
PASSWORD = "contesthelper-admin-2026"
DJ_USER = "admin"
DJ_PASS = "Wz1bMs4jdN1E8iKC"

PASS = 0
FAIL = 0
CURRENT_TEST = [None]


def _log(stage, msg):
    print(f"  [{stage}] {msg}")


def expect(cond, name, detail=""):
    global PASS, FAIL
    test = CURRENT_TEST[0] or "?"
    if cond:
        PASS += 1
        print(f"  ✅ [{test}] {name}  {detail}")
    else:
        FAIL += 1
        print(f"  ❌ [{test}] {name}  {detail}")


def setup_test(name):
    CURRENT_TEST[0] = name
    print(f"\n=== {name} ===")


def section(name):
    print(f"\n----- {name} -----")


class Client:
    """共享 HTTP client（带 cookie 管理）"""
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
        req = urllib.request.Request(url, data=data, method=method,
                                   headers={"Content-Type": "application/json"} if data else {})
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
    def post(self, path, body=None, **kw):
        return self._request("POST", path, body=body, **kw)
    def put(self, path, body=None, **kw):
        return self._request("PUT", path, body=body, **kw)
    def patch(self, path, body=None, **kw):
        return self._request("PATCH", path, body=body, **kw)
    def delete(self, path, **kw):
        return self._request("DELETE", path, **kw)


def login():
    c = Client()
    code, _ = c.post("/api/auth/login", {"username": USERNAME, "password": PASSWORD})
    assert code == 200, f"登录失败 {code}"
    return c


def dj_get(path):
    """直连 DOMjudge（用于读 OJ 数据，验证后端同步是否成功）"""
    auth = "Basic " + base64.b64encode(f"{DJ_USER}:{DJ_PASS}".encode()).decode()
    req = urllib.request.Request(DJ_BASE + path, headers={"Authorization": auth})
    return json.loads(urllib.request.urlopen(req, timeout=15).read().decode())


def wait_until(predicate, timeout=60, interval=1, desc="condition"):
    """轮询等到 predicate 为 True。"""
    deadline = time.time() + timeout
    while time.time() < deadline:
        if predicate():
            return True
        time.sleep(interval)
    print(f"  ⚠️ timeout waiting for {desc}")
    return False


def cleanup_contest(c, cid):
    """尝试删除比赛（无视失败）。"""
    try:
        c.delete(f"/api/contests/{cid}/")
    except Exception:
        pass


def cleanup_room(c, rid):
    try:
        c.delete(f"/api/rooms/{rid}/")
    except Exception:
        pass


def print_summary(stage_name):
    global PASS, FAIL
    print(f"\n===== {stage_name} 结果: pass={PASS} fail={FAIL} =====")
    return FAIL == 0


def unique(prefix):
    """生成唯一标识（避免测试间冲突）"""
    return f"{prefix}{int(time.time() * 1000) % 100000}"