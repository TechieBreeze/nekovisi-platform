"""DOMjudge 榜单适配器 — 实现 CCS Contest API 的 scoreboard 拉取"""

import httpx

from app.services.oj_scoreboard_base import (
    OjScoreboardAdapter,
    ProblemResult,
    RawScoreboardData,
    ScoreboardProblem,
    ScoreboardRow,
    ScoreboardState,
    ScoreboardTeam,
    SubmissionRun,
)


class DomjudgeScoreboardAdapter(OjScoreboardAdapter):
    """DOMjudge 适配器，通过 /api/v4 端点拉取数据"""

    @staticmethod
    def _normalize_base_url(base_url: str) -> str:
        """规范化 base_url，确保返回不含 /api/v4 后缀的根 URL。

        无论输入是:
          - https://host
          - https://host/api
          - https://host/api/v4
          - https://host/api/v4/
        都返回 https://host（不带尾部斜杠），方便后续拼接 /api/v4/...。
        """
        url = base_url.rstrip("/")
        if url.endswith("/api/v4"):
            url = url[: -len("/api/v4")]
        elif url.endswith("/api"):
            url = url[: -len("/api")]
        return url

    def _api_url(self, base_url: str, path: str) -> str:
        """拼接完整 API URL。path 应以 / 开头，如 /contests/{id}/scoreboard"""
        root = self._normalize_base_url(base_url)
        return f"{root}/api/v4{path}"

    def fetch_scoreboard(self, base_url: str, auth: tuple[str, str],
                         contest_id: str, public: bool = False) -> RawScoreboardData:
        with httpx.Client(timeout=30) as client:
            # scoreboard
            resp = client.get(
                self._api_url(base_url, f"/contests/{contest_id}/scoreboard"),
                params={"public": str(public).lower()},
                auth=auth,
            )
            resp.raise_for_status()
            scoreboard = resp.json()

            # teams
            teams_resp = client.get(
                self._api_url(base_url, f"/contests/{contest_id}/teams"), auth=auth
            )
            teams_resp.raise_for_status()
            raw_teams = {t["id"]: t for t in teams_resp.json()}

            # problems
            problems_resp = client.get(
                self._api_url(base_url, f"/contests/{contest_id}/problems"), auth=auth
            )
            problems_resp.raise_for_status()
            raw_problems = problems_resp.json()

            # organizations
            orgs_resp = client.get(
                self._api_url(base_url, "/organizations"), auth=auth
            )
            orgs_resp.raise_for_status()
            orgs = {o["id"]: o for o in orgs_resp.json()}

        # 转换为统一格式
        teams: dict[str, ScoreboardTeam] = {}
        for tid, t in raw_teams.items():
            org_id = t.get("organization_id")
            org_name = orgs.get(org_id, {}).get("name", "") if org_id else ""
            teams[tid] = ScoreboardTeam(
                id=tid,
                name=t.get("name", ""),
                display_name=t.get("display_name", ""),
                organization=org_name,
            )

        problems = sorted(raw_problems, key=lambda p: p.get("ordinal", 0))
        problem_list = [
            ScoreboardProblem(id=p["id"], label=p.get("label", p["id"]), name=p.get("name", ""))
            for p in problems
        ]

        rows = []
        for row in scoreboard.get("rows", []):
            prob_results = []
            for pr in row.get("problems", []):
                prob_results.append(ProblemResult(
                    problem_id=pr.get("problem_id", ""),
                    num_judged=pr.get("num_judged", 0),
                    num_pending=pr.get("num_pending", 0),
                    solved=pr.get("solved", False),
                    time=pr.get("time", 0),
                    first_to_solve=pr.get("first_to_solve", False),
                ))
            rows.append(ScoreboardRow(
                rank=row.get("rank", 0),
                team_id=row["team_id"],
                num_solved=row.get("score", {}).get("num_solved", 0),
                total_time=row.get("score", {}).get("total_time", 0),
                problems=prob_results,
            ))

        state_raw = scoreboard.get("state", {})
        state = ScoreboardState(
            started=state_raw.get("started"),
            frozen=state_raw.get("frozen"),
            ended=state_raw.get("ended"),
            thawed=state_raw.get("thawed"),
            finalized=state_raw.get("finalized"),
        )

        return RawScoreboardData(
            rows=rows,
            teams=teams,
            problems=problem_list,
            state=state,
            contest_time=scoreboard.get("contest_time", ""),
        )

    # ------------------------------------------------------------------
    # fetch_submissions: 保留原始 judgement_type_id 和 judgement_id
    # ------------------------------------------------------------------

    def fetch_submissions(self, base_url: str, auth: tuple[str, str],
                          contest_id: str) -> list[SubmissionRun]:
        with httpx.Client(timeout=30) as client:
            judgements_resp = client.get(
                self._api_url(base_url, f"/contests/{contest_id}/judgements"), auth=auth
            )
            judgements_resp.raise_for_status()
            judgements = judgements_resp.json()

            submissions_resp = client.get(
                self._api_url(base_url, f"/contests/{contest_id}/submissions"), auth=auth
            )
            submissions_resp.raise_for_status()
            submissions = submissions_resp.json()

        # submission_id → 最新 judgement
        judgement_map: dict[str, dict] = {}
        for j in judgements:
            sid = j.get("submission_id")
            if sid:
                judgement_map[sid] = j

        runs = []
        for sub in submissions:
            sid = sub["id"]
            j = judgement_map.get(sid)
            if j:
                verdict = j.get("judgement_type_id", "")
                jid = j.get("id", "")
                if verdict == "AC":
                    status = "correct"
                elif verdict:
                    status = "incorrect"
                else:
                    status = "pending"
            else:
                verdict = None
                jid = None
                status = "pending"

            runs.append(SubmissionRun(
                team_id=sub["team_id"],
                problem_id=sub["problem_id"],
                contest_time=sub.get("contest_time", ""),
                status=status,
                submission_id=sid,
                judgement_type_id=verdict if verdict else None,
                judgement_id=jid if jid else None,
            ))

        return runs

    # ------------------------------------------------------------------
    # fetch_organizations: 从 /api/v4/organizations 拉取组织列表
    # ------------------------------------------------------------------

    def fetch_organizations(self, base_url: str, auth: tuple[str, str],
                            contest_id: str) -> list[dict]:
        try:
            with httpx.Client(timeout=30) as client:
                resp = client.get(
                    self._api_url(base_url, "/organizations"), auth=auth
                )
                resp.raise_for_status()
                raw = resp.json()
            return [{"id": o["id"], "name": o.get("name", ""), **o} for o in raw]
        except Exception:
            return []

    # ------------------------------------------------------------------
    # fetch_judgement_types: 从 /api/v4/contests/{id}/judgement-types 拉取
    # ------------------------------------------------------------------

    def fetch_judgement_types(self, base_url: str, auth: tuple[str, str],
                             contest_id: str) -> list[dict]:
        try:
            with httpx.Client(timeout=30) as client:
                resp = client.get(
                    self._api_url(base_url, f"/contests/{contest_id}/judgement-types"),
                    auth=auth,
                )
                resp.raise_for_status()
                raw = resp.json()
            return [
                {
                    "id": jt["id"],
                    "name": jt.get("name", ""),
                    "solved": jt.get("solved", False),
                    "penalty": jt.get("penalty", False),
                }
                for jt in raw
            ]
        except Exception:
            # 回退到父类默认集合
            return super().fetch_judgement_types(base_url, auth, contest_id)

    # ------------------------------------------------------------------
    # fetch_state: 从 /api/v4/contests/{id}/state 拉取比赛状态
    # ------------------------------------------------------------------

    def fetch_state(self, base_url: str, auth: tuple[str, str],
                    contest_id: str) -> dict | None:
        try:
            with httpx.Client(timeout=30) as client:
                resp = client.get(
                    self._api_url(base_url, f"/contests/{contest_id}/state"),
                    auth=auth,
                )
                resp.raise_for_status()
                return resp.json()
        except Exception:
            return None
