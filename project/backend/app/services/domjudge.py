"""DOMjudge API 客户端 — 测试连接 + 推送账号"""

import httpx

from app.models.account import Account


def test_connection(base_url: str, username: str, password: str) -> dict:
    """测试 DOMjudge 连接

    GET {base_url}/api/info，返回 {"ok": True, "version": ...} 或 {"ok": False, "error": ...}
    """
    try:
        with httpx.Client(timeout=30) as client:
            resp = client.get(
                f"{base_url}/api/info",
                auth=(username, password),
            )
            resp.raise_for_status()
            info = resp.json()
            return {"ok": True, "version": info.get("version", "unknown")}
    except httpx.HTTPStatusError as e:
        return {
            "ok": False,
            "error": f"HTTP {e.response.status_code}: {e.response.text[:200]}",
        }
    except httpx.RequestError as e:
        return {"ok": False, "error": f"Connection error: {str(e)}"}


def push_single_account(
    base_url: str, username: str, password: str, account: Account
) -> dict:
    """推送单个账号到 DOMjudge

    Step 1: POST /api/teams 创建队伍
    Step 2: POST /api/users 创建用户

    使用 form-urlencoded (data=) 而非 JSON。
    返回 {"ok": True} 或 {"ok": False, "error": str}
    """
    try:
        with httpx.Client(timeout=30) as client:
            auth = (username, password)

            # Step 1: 创建队伍
            team_data = {
                "id": account.username,
                "name": account.display_name or account.username,
                "display_name": account.display_name or account.username,
            }
            team_resp = client.post(
                f"{base_url}/api/teams",
                data=team_data,
                auth=auth,
            )
            team_resp.raise_for_status()

            # Step 2: 创建用户
            user_data = {
                "username": account.username,
                "name": account.display_name or account.username,
                "password": account.password,
                "enabled": "true",
                "teamId": account.username,
                "roles[]": "team",
            }
            user_resp = client.post(
                f"{base_url}/api/users",
                data=user_data,
                auth=auth,
            )
            user_resp.raise_for_status()

            return {"ok": True}

    except httpx.HTTPStatusError as e:
        return {
            "ok": False,
            "error": f"HTTP {e.response.status_code}: {e.response.text[:200]}",
        }
    except httpx.RequestError as e:
        return {"ok": False, "error": f"Connection error: {str(e)}"}
