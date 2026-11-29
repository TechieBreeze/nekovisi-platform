package com.contesthelper.service;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * OJ 榜单适配器基类 — 定义统一数据结构和适配器接口，各 OJ 实现各自的适配器。
 *
 * 这是 OJ 适配器模式的参考实现。添加新 OJ 支持时：
 * 1. 创建 OjScoreboardXxx.java 实现本类中的 OjScoreboardAdapter 接口
 * 2. 在 OjScoreboardFactory 中注册
 *
 * 对应 Python services/oj_scoreboard_base.py。
 */
public final class OjScoreboardBase {

    private OjScoreboardBase() {
    }

    /** 统一的题目信息 — 对应 ScoreboardProblem dataclass */
    public record ScoreboardProblem(String id, String label, String name, String color) {
        public ScoreboardProblem(String id, String label, String name) {
            this(id, label, name, null);
        }
    }

    /** 统一的队伍信息 — 对应 ScoreboardTeam dataclass */
    public record ScoreboardTeam(String id, String name, String displayName, String organization,
                                 boolean hidden, List<String> groupIds) {
        public ScoreboardTeam {
            groupIds = groupIds == null ? List.of() : List.copyOf(groupIds);
        }
        public ScoreboardTeam(String id, String name, String displayName, String organization) {
            this(id, name, displayName, organization, false, List.of());
        }
    }

    /** 单题结果 — 对应 ProblemResult dataclass（time 单位：分钟） */
    public record ProblemResult(String problemId, int numJudged, int numPending,
                                boolean solved, int time, boolean firstToSolve) {
        // Python 默认值: num_judged=0, num_pending=0, solved=False, time=0, first_to_solve=False
    }

    /** 统一的榜单行 — 对应 ScoreboardRow dataclass */
    public record ScoreboardRow(int rank, String teamId, int numSolved, int totalTime,
                                List<ProblemResult> problems) {
        // Python 默认值: problems 默认空列表
        public ScoreboardRow {
            problems = problems == null ? List.of() : problems;
        }
    }

    /** 比赛状态 — 对应 ScoreboardState dataclass（各字段可为 null） */
    public record ScoreboardState(String started, String frozen, String ended,
                                  String thawed, String finalized) {
    }

    /** 适配器返回的统一原始数据 — 对应 RawScoreboardData dataclass */
    public record RawScoreboardData(List<ScoreboardRow> rows, Map<String, ScoreboardTeam> teams,
                                    List<ScoreboardProblem> problems, ScoreboardState state,
                                    String contestTime) {
        // Python 默认值: contest_time=""
        public RawScoreboardData {
            contestTime = contestTime == null ? "" : contestTime;
        }
    }

    /** 统一的提交记录（resolver 用）— 对应 SubmissionRun dataclass */
    public record SubmissionRun(String teamId, String problemId, String contestTime, String status,
                                String submissionId, String judgementTypeId, String judgementId) {
        // Python 默认值: submission_id="", judgement_type_id=None, judgement_id=None
        public SubmissionRun {
            submissionId = submissionId == null ? "" : submissionId;
        }
    }

    /** OJ 榜单适配器接口 — 对应 OjScoreboardAdapter 抽象基类 */
    public interface OjScoreboardAdapter {

        /** 拉取榜单数据 — 对应 fetch_scoreboard */
        RawScoreboardData fetchScoreboard(String baseUrl, String username, String password,
                                          String contestId, boolean publicBoard);

        /** 拉取提交记录（resolver 需要）— 对应 fetch_submissions */
        List<SubmissionRun> fetchSubmissions(String baseUrl, String username, String password,
                                             String contestId);

        /** 获取组织/学校列表。默认返回空列表，子类可覆盖 — 对应 fetch_organizations */
        default List<Map<String, Object>> fetchOrganizations(String baseUrl, String username,
                                                             String password, String contestId) {
            return List.of();
        }

        /** 获取判题类型列表。默认返回标准 ICPC judgement types — 对应 fetch_judgement_types */
        default List<Map<String, Object>> fetchJudgementTypes(String baseUrl, String username,
                                                              String password, String contestId) {
            return DEFAULT_JUDGEMENT_TYPES;
        }

        /** 获取比赛状态。默认返回 null，由上层从本地 Contest 配置推导 — 对应 fetch_state */
        default Map<String, Object> fetchState(String baseUrl, String username,
                                               String password, String contestId) {
            return null;
        }
    }

    /** 默认标准 ICPC judgement types — 对应基类 fetch_judgement_types 默认返回 */
    public static final List<Map<String, Object>> DEFAULT_JUDGEMENT_TYPES = List.of(
            judgementType("AC", "Accepted", true, false),
            judgementType("WA", "Wrong Answer", false, true),
            judgementType("TLE", "Time Limit Exceeded", false, true),
            judgementType("RTE", "Run Time Error", false, true),
            judgementType("CE", "Compile Error", false, false),
            judgementType("NO", "No Output", false, false)
    );

    private static Map<String, Object> judgementType(String id, String name, boolean solved, boolean penalty) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", id);
        m.put("name", name);
        m.put("solved", solved);
        m.put("penalty", penalty);
        return m;
    }
}
