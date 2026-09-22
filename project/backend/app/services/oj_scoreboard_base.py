"""OJ 榜单适配器基类 — 定义统一接口，各 OJ 实现各自的适配器

这是 OJ 适配器模式的参考实现。添加新 OJ 支持时：
1. 创建 oj_scoreboard_{oj_type}.py 实现本文件中的 OjScoreboardAdapter
2. 在 oj_scoreboard_factory.py 的 _ADAPTERS 中注册

完整架构说明见 docs/oj-adapter-guide.md
"""

from abc import ABC, abstractmethod
from dataclasses import dataclass, field


@dataclass
class ScoreboardProblem:
    """统一的题目信息"""
    id: str
    label: str
    name: str


@dataclass
class ScoreboardTeam:
    """统一的队伍信息"""
    id: str
    name: str
    display_name: str
    organization: str


@dataclass
class ProblemResult:
    """单题结果"""
    problem_id: str
    num_judged: int = 0
    num_pending: int = 0
    solved: bool = False
    time: int = 0  # 分钟
    first_to_solve: bool = False


@dataclass
class ScoreboardRow:
    """统一的榜单行"""
    rank: int
    team_id: str
    num_solved: int
    total_time: int
    problems: list[ProblemResult] = field(default_factory=list)


@dataclass
class ScoreboardState:
    """比赛状态"""
    started: str | None = None
    frozen: str | None = None
    ended: str | None = None
    thawed: str | None = None
    finalized: str | None = None


@dataclass
class RawScoreboardData:
    """适配器返回的统一原始数据"""
    rows: list[ScoreboardRow]
    teams: dict[str, ScoreboardTeam]  # team_id -> team
    problems: list[ScoreboardProblem]
    state: ScoreboardState
    contest_time: str = ""


@dataclass
class SubmissionRun:
    """统一的提交记录（resolver 用）"""
    team_id: str
    problem_id: str
    contest_time: str  # "H:MM:SS" 格式
    status: str  # "correct" | "incorrect" | "pending"
    submission_id: str = ""
    judgement_type_id: str | None = None  # 原始 verdict，如 AC/WA/TLE/RTE/CE
    judgement_id: str | None = None       # OJ 原始 judgement id


class OjScoreboardAdapter(ABC):
    """OJ 榜单适配器抽象基类"""

    @abstractmethod
    def fetch_scoreboard(self, base_url: str, auth: tuple[str, str],
                         contest_id: str, public: bool = False) -> RawScoreboardData:
        """拉取榜单数据"""
        ...

    @abstractmethod
    def fetch_submissions(self, base_url: str, auth: tuple[str, str],
                          contest_id: str) -> list[SubmissionRun]:
        """拉取提交记录（resolver 需要）"""
        ...

    def fetch_organizations(self, base_url: str, auth: tuple[str, str],
                            contest_id: str) -> list[dict]:
        """获取组织/学校列表。默认返回空列表，子类可覆盖。"""
        return []

    def fetch_judgement_types(self, base_url: str, auth: tuple[str, str],
                             contest_id: str) -> list[dict]:
        """获取判题类型列表。默认返回标准 ICPC judgement types。"""
        return [
            {"id": "AC", "name": "Accepted", "solved": True, "penalty": False},
            {"id": "WA", "name": "Wrong Answer", "solved": False, "penalty": True},
            {"id": "TLE", "name": "Time Limit Exceeded", "solved": False, "penalty": True},
            {"id": "RTE", "name": "Run Time Error", "solved": False, "penalty": True},
            {"id": "CE", "name": "Compile Error", "solved": False, "penalty": False},
            {"id": "NO", "name": "No Output", "solved": False, "penalty": False},
        ]

    def fetch_state(self, base_url: str, auth: tuple[str, str],
                    contest_id: str) -> dict | None:
        """获取比赛状态。默认返回 None，由上层从本地 Contest 配置推导。"""
        return None
