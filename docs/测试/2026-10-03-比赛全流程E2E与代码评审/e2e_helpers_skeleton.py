"""e2e_helpers_skeleton.py — 最小可复用骨架

所有子代理基于此扩展。完整版由子代理 B 输出为 e2e_helpers.py。

约定：
  - BASE = 后端地址
  - DJ_BASE = DOMjudge 地址
  - DJ_USER / DJ_PASS = DJ 凭据
  - Client() 自带 cookie 管理
  - PASS / FAIL 全局计数
"""
import base64
import http.cookiejar
import json
import time
import urllib.error
import urllib.parse
import urllib.request

BASE = "http://127.0.0.1:8800"
DJ_BASE = "http://127.0.0.1:12345"
USERNAME = "admin"
PASSWORD = "contesthelper-admin-2026"
DJ_USER = "admin"
DJ_PASS = "TestAdmin2026"

PASS = 0
FAIL = 0
CURRENT_TEST = [None]


def expect(cond, name, detail=""):
    """软断言：失败计数但不中断后续"""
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


def unique(prefix="PFX"):
    """生成唯一后缀（毫秒时间戳末 5 位 + 随机）"""
    import random
    return f"{prefix}{int(time.time()) % 100000:05d}{random.randint(0, 99):02d}"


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

    def get(self, path, **kw): return self._request("GET", path, **kw)
    def post(self, path, body=None, **kw): return self._request("POST", path, body=body, **kw)
    def put(self, path, body=None, **kw): return self._request("PUT", path, body=body, **kw)
    def patch(self, path, body=None, **kw): return self._request("PATCH", path, body=body, **kw)
    def delete(self, path, **kw): return self._request("DELETE", path, **kw)


def login():
    c = Client()
    code, _ = c.post("/api/auth/login", {"username": USERNAME, "password": PASSWORD})
    assert code == 200, f"登录失败 {code}"
    return c


def dj_get(path):
    """直连 DOMjudge（带 Basic Auth）"""
    auth = "Basic " + base64.b64encode(f"{DJ_USER}:{DJ_PASS}".encode()).decode()
    req = urllib.request.Request(DJ_BASE + path, headers={"Authorization": auth})
    return json.loads(urllib.request.urlopen(req, timeout=15).read().decode())


def dj_delete(path):
    """直连 DOMjudge DELETE"""
    auth = "Basic " + base64.b64encode(f"{DJ_USER}:{DJ_PASS}".encode()).decode()
    req = urllib.request.Request(DJ_BASE + path, method="DELETE",
                                 headers={"Authorization": auth})
    try:
        urllib.request.urlopen(req, timeout=15)
        return True
    except Exception:
        return False


def wait_until(predicate, timeout=60, interval=1, desc="condition"):
    """轮询等到 predicate 为 True"""
    deadline = time.time() + timeout
    while time.time() < deadline:
        if predicate():
            return True
        time.sleep(interval)
    print(f"  ⚠️ timeout waiting for {desc}")
    return False


# ────────────────────────────────────────────────────
# 下面是子代理 B 必须扩展的函数（占位）
# ────────────────────────────────────────────────────

def preflight_check(c):
    """跑前检查：服务 + DJ + OJ config — 子代理 B 必须实现"""
    raise NotImplementedError("sub-agent B must implement")


def cleanup_previous_round(c, prefix="E2E_"):
    """清理上一轮 fixture — 子代理 B 必须实现"""
    raise NotImplementedError("sub-agent B must implement")


def assert_no_phantom_push(c, cid, account_type="contest"):
    """对账：本地 success == DJ teams — 子代理 B 必须实现"""
    raise NotImplementedError("sub-agent B must implement")


def assert_username_stable(before, after):
    """重推后原账号 username 不变 — 子代理 B 必须实现"""
    raise NotImplementedError("sub-agent B must implement")


def wait_for_push_complete(c, cid, timeout=60):
    """轮询 push-status 直到 completed — 子代理 B 必须实现"""
    raise NotImplementedError("sub-agent B must implement")


def print_summary():
    """打印 PASS/FAIL 总数"""
    print(f"\n========== SUMMARY ==========")
    print(f"  ✅ PASS: {PASS}")
    print(f"  ❌ FAIL: {FAIL}")
    print(f"  总计:   {PASS + FAIL}")
    return FAIL
