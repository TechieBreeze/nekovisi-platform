"""DOMjudge Web Session 客户端 — 通过模拟 Web 界面操作绕过 REST API 限制

注意：本模块是 DOMjudge 专属的，因为 DOMjudge REST API 不支持删除操作，
必须通过 Web 管理界面模拟表单提交来实现删除。

HOJ 等其他 OJ 系统如果 API 直接支持删除，则不需要类似的 Web 客户端。
适配器的 supports_web_operations() 方法用于声明是否需要此类操作。
"""

import re
import time

import httpx

# Session 验证缓存时间（秒）— 在此时间内不重复 GET /jury 验证
_LOGIN_CACHE_TTL = 120


class DomjudgeWebClient:
    """通过 Web 管理界面操作 DOMjudge（用于 REST API 不支持的操作如删除用户/团队）"""

    def __init__(self, base_url: str, username: str, password: str):
        self.base_url = base_url.rstrip("/")
        self.username = username
        self.password = password
        self.client = httpx.Client(timeout=30, follow_redirects=True)
        self._logged_in = False
        self._last_verified: float = 0

    def _ensure_login(self):
        """确保已登录，session 过期时自动重新登录。带时间缓存减少验证请求。"""
        if self._logged_in and (time.time() - self._last_verified) < _LOGIN_CACHE_TTL:
            return
        if self._logged_in:
            r = self.client.get(f"{self.base_url}/jury")
            if r.status_code == 200 and "/login" not in str(r.url):
                self._last_verified = time.time()
                return
        self._login()

    def _login(self):
        """登录 Web 界面获取 session cookie"""
        login_page = self.client.get(f"{self.base_url}/login")
        csrf_match = re.search(
            r'name="_csrf_token".*?value="([^"]+)"', login_page.text
        )
        csrf_token = csrf_match.group(1) if csrf_match else ""
        resp = self.client.post(
            f"{self.base_url}/login",
            data={
                "_username": self.username,
                "_password": self.password,
                "_csrf_token": csrf_token,
            },
        )
        # 验证登录是否成功（失败时会重定向回 /login）
        if "/login" in str(resp.url):
            self._logged_in = False
            raise RuntimeError(f"DOMjudge Web 登录失败：请检查用户名和密码 ({self.base_url})")
        self._logged_in = True
        self._last_verified = time.time()

    def delete_user(self, userid: int) -> dict:
        """删除用户 — POST /jury/users/{userid}/delete"""
        self._ensure_login()
        r = self.client.post(f"{self.base_url}/jury/users/{userid}/delete")
        if r.status_code == 200 and "/jury/users" in str(r.url):
            return {"ok": True}
        return {"ok": False, "error": f"Delete failed: status={r.status_code}"}

    def delete_team(self, teamid: int) -> dict:
        """删除团队 — POST /jury/teams/{teamid}/delete"""
        self._ensure_login()
        r = self.client.post(f"{self.base_url}/jury/teams/{teamid}/delete")
        if r.status_code == 200 and "/jury/teams" in str(r.url):
            return {"ok": True}
        return {"ok": False, "error": f"Delete failed: status={r.status_code}"}

    def delete_category(self, categoryid: int) -> dict:
        """删除分组 — POST /jury/categories/{categoryid}/delete"""
        self._ensure_login()
        r = self.client.post(f"{self.base_url}/jury/categories/{categoryid}/delete")
        if r.status_code == 200 and "/jury/categories" in str(r.url):
            return {"ok": True}
        return {"ok": False, "error": f"Delete failed: status={r.status_code}"}

    def delete_organization(self, orgid: int) -> dict:
        """删除组织/Affiliation — POST /jury/affiliations/{orgid}/delete"""
        self._ensure_login()
        r = self.client.post(f"{self.base_url}/jury/affiliations/{orgid}/delete")
        if r.status_code == 200 and "/jury/affiliations" in str(r.url):
            return {"ok": True}
        return {"ok": False, "error": f"Delete failed: status={r.status_code}"}

    def delete_contest(self, cid: int) -> dict:
        """删除比赛 — POST /jury/contests/{cid}/delete"""
        self._ensure_login()
        r = self.client.post(f"{self.base_url}/jury/contests/{cid}/delete")
        if r.status_code == 200 and "/jury/contests" in str(r.url):
            return {"ok": True}
        return {"ok": False, "error": f"Delete failed: status={r.status_code}"}

    def update_contest_settings(self, contest_cid, settings: dict) -> dict:
        """更新比赛设置（通过 Web 编辑页面提交表单）

        contest_cid: 比赛的内部数字 ID（用于 /jury/contests/{cid}/edit URL）
        settings 支持的 key:
        - medalsEnabled: bool
        - processBalloons: bool
        - openToAllTeams: bool
        - teamCategoryNames: list[str]  (group 名称列表，如 ["外校组", "校内组"]，从页面 option 中按名称匹配)
        """
        self._ensure_login()

        # 先切换到目标 contest（DOMjudge 要求 session 中的当前 contest 和编辑的一致）
        self.client.get(f"{self.base_url}/jury/change-contest/{contest_cid}")

        # 获取编辑页面（需要 CSRF token 和当前表单值）
        edit_url = f"{self.base_url}/jury/contests/{contest_cid}/edit"
        page = self.client.get(edit_url)
        if page.status_code != 200:
            return {"ok": False, "error": f"获取编辑页面失败: {page.status_code}"}

        # 提取页面上所有 contest[...] 表单字段的当前值（保留现有设置）
        form_data: dict = {}

        # 提取所有 <input>（统一处理 text/number/hidden/radio/checkbox）
        for m in re.finditer(
            r'<input[^>]*name="(contest\[[^\]]*\])"[^>]*>', page.text
        ):
            full_tag = m.group(0)
            field_name = m.group(1)
            if 'type="radio"' in full_tag or 'type="checkbox"' in full_tag:
                # radio/checkbox: 只取 checked 的那个的 value
                if "checked" in full_tag:
                    val_match = re.search(r'value="([^"]*)"', full_tag)
                    if val_match:
                        form_data[field_name] = val_match.group(1)
            else:
                # text, number, hidden 等
                val_match = re.search(r'value="([^"]*)"', full_tag)
                if val_match:
                    form_data[field_name] = val_match.group(1)

        # 提取 <select> 中 selected 的 option
        for sel_m in re.finditer(
            r'<select[^>]*name="(contest\[[^\]]*\](?:\[\])?)"[^>]*>(.*?)</select>',
            page.text, re.DOTALL
        ):
            sel_name = sel_m.group(1)
            sel_body = sel_m.group(2)
            # 匹配 selected option（两种属性顺序）
            selected_values = re.findall(r'<option value="([^"]*)"[^>]*selected', sel_body)
            if not selected_values:
                selected_values = re.findall(r'<option[^>]*selected[^>]*value="([^"]*)"', sel_body)
            if "[]" in sel_name:
                # 只有有 selected 值时才加入 form_data（空列表不传，避免清空）
                if selected_values:
                    form_data[sel_name] = selected_values
            elif selected_values:
                form_data[sel_name] = selected_values[0]

        # 提取 <textarea>
        for m in re.finditer(
            r'<textarea[^>]*name="(contest\[[^\]]*\])"[^>]*>(.*?)</textarea>',
            page.text, re.DOTALL
        ):
            form_data[m.group(1)] = m.group(2)

        # 提取 CSRF token（确保覆盖）
        csrf_match = re.search(
            r'name="contest\[_token\]"[^>]*value="([^"]+)"', page.text
        )
        if not csrf_match:
            csrf_match = re.search(r'value="([^"]+)"[^>]*name="contest\[_token\]"', page.text)
        if csrf_match:
            form_data["contest[_token]"] = csrf_match.group(1)

        # 现在覆盖需要修改的设置
        if "medalsEnabled" in settings:
            # radio button: value="1" (yes) or value="0" (no)
            form_data["contest[medalsEnabled]"] = "1" if settings["medalsEnabled"] else "0"

        if "processBalloons" in settings:
            # radio button: value="1" (yes) or value="0" (no)
            form_data["contest[processBalloons]"] = "1" if settings["processBalloons"] else "0"

        if "openToAllTeams" in settings:
            # radio button: value="1" (yes) or value="0" (no)
            form_data["contest[openToAllTeams]"] = "1" if settings["openToAllTeams"] else "0"

        # 文本字段直接覆盖
        for key in ("name", "starttimeString", "endtimeString", "freezetimeString",
                    "unfreezetimeString", "activatetimeString", "deactivatetimeString"):
            if key in settings:
                form_data[f"contest[{key}]"] = settings[key] or ""

        if "teamCategoryIds" in settings:
            # 直接用 categoryid 作为 option value（已验证和页面一致）
            form_data["contest[teamCategories][]"] = [str(cid) for cid in settings["teamCategoryIds"]]
        elif "teamCategoryNames" in settings:
            # 从页面的 teamCategories select 中按名称匹配找到 option value
            sel_match = re.search(
                r'<select[^>]*name="contest\[teamCategories\]\[\]"[^>]*>(.*?)</select>',
                page.text, re.DOTALL
            )
            if sel_match:
                all_options = re.findall(
                    r'<option value="(\d+)"[^>]*>([^<]+)</option>', sel_match.group(1)
                )
                target_names = set(settings["teamCategoryNames"])
                matched_values = [val for val, label in all_options if label.strip() in target_names]
                if matched_values:
                    form_data["contest[teamCategories][]"] = matched_values

        # 确保有 save 按钮
        form_data["contest[save]"] = ""

        r = self.client.post(edit_url, data=form_data)
        final_url = str(r.url)
        if r.status_code == 200 and "/jury/contests" in final_url and "/edit" not in final_url:
            return {"ok": True}
        return {"ok": False, "error": f"提交失败: status={r.status_code}, url={final_url}"}

    def close(self):
        """关闭 HTTP 客户端"""
        self.client.close()

    def set_group_external_id(self, category_id: int, external_id: str, name: str) -> dict:
        """设置 group 的 external id（通过 Web 编辑页面）

        category_id: DOMjudge jury 界面中的数字 ID（URL 中的 /jury/categories/{id}/edit）
        external_id: 要设置的 external id（如 2026JinMa-contest-校内组）
        name: group 名称
        """
        self._ensure_login()
        edit_url = f"{self.base_url}/jury/categories/{category_id}/edit"

        # 先 GET 编辑页面获取完整表单
        page = self.client.get(edit_url)
        if page.status_code != 200:
            return {"ok": False, "error": f"获取编辑页面失败: {page.status_code}"}

        # 解析页面上所有 team_category[...] 表单字段
        form_data: dict = {}

        # 提取所有 <input> 的 name 和 value（包括 text, number, hidden）
        for m in re.finditer(
            r'<input[^>]*name="(team_category\[[^\]]*\])"[^>]*>', page.text
        ):
            full_tag = m.group(0)
            field_name = m.group(1)
            # 对于 radio button，只取 checked 的那个
            if 'type="radio"' in full_tag:
                if "checked" in full_tag:
                    val_match = re.search(r'value="([^"]*)"', full_tag)
                    if val_match:
                        form_data[field_name] = val_match.group(1)
            elif 'type="checkbox"' in full_tag:
                # checkbox 只在 checked 时提交
                if "checked" in full_tag:
                    val_match = re.search(r'value="([^"]*)"', full_tag)
                    form_data[field_name] = val_match.group(1) if val_match else "1"
            else:
                # text, number, hidden 等
                val_match = re.search(r'value="([^"]*)"', full_tag)
                if val_match:
                    form_data[field_name] = val_match.group(1)

        # 覆盖我们要设置的字段
        form_data["team_category[externalid]"] = external_id
        form_data["team_category[name]"] = name
        form_data["team_category[save]"] = ""

        r = self.client.post(edit_url, data=form_data)
        # DOMjudge 编辑成功后重定向到 /jury/categories 或 /jury/categories/{id}（不含 /edit）
        final_url = str(r.url)
        if r.status_code == 200 and "/jury/categories" in final_url and "/edit" not in final_url:
            return {"ok": True}
        return {"ok": False, "error": f"Set external id failed: status={r.status_code}, url={final_url}"}


# 缓存：每个 OjConfig id 维护一个 WebClient 实例
_web_clients: dict[int, DomjudgeWebClient] = {}


def get_web_client(config_id: int, base_url: str, username: str, password: str) -> DomjudgeWebClient:
    """获取或创建 Web 客户端（带缓存）"""
    if config_id not in _web_clients:
        _web_clients[config_id] = DomjudgeWebClient(base_url, username, password)
    client = _web_clients[config_id]
    # 如果配置变了，重建
    if client.base_url != base_url.rstrip("/") or client.username != username:
        client.close()
        _web_clients[config_id] = DomjudgeWebClient(base_url, username, password)
    return _web_clients[config_id]
