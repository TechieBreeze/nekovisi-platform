package com.contesthelper.service;

import org.springframework.stereotype.Service;

import java.util.*;

/**
 * Mock 提交数据生成器 — 对应 services/mock_contest.py。
 * 基于比赛配置随机生成模拟提交数据，用于测试 Resolver、榜单等功能，无需真实 OJ 数据。
 * 纯数据生成，不依赖数据库。
 */
@Service
public class MockContestService {

    // 错误 verdict 分布：WA(50%) / TLE(25%) / RTE(15%) / CE(10%)
    private static final List<String> ERROR_VERDICTS = buildErrorVerdicts();

    private static List<String> buildErrorVerdicts() {
        List<String> list = new ArrayList<>(100);
        for (int i = 0; i < 50; i++) {
            list.add("WA");
        }
        for (int i = 0; i < 25; i++) {
            list.add("TLE");
        }
        for (int i = 0; i < 15; i++) {
            list.add("RTE");
        }
        for (int i = 0; i < 10; i++) {
            list.add("CE");
        }
        return list;
    }

    /**
     * 生成 mock 提交+判题数据 — 对应 generate_mock_submissions。
     *
     * @param teams           [{"id": "team001", "group": "大学组"}, ...]
     * @param problems        [{"id": "A", "label": "A"}, ...]
     * @param durationMinutes 比赛时长（分钟）
     * @param freezeMinutes   封榜时长（分钟）
     * @param seed            随机种子，null 则随机
     * @return list of {"team_id", "problem_id", "contest_time", "judgement_type_id", "submission_id"}，按 contest_time 排序
     */
    public List<Map<String, Object>> generateMockSubmissions(List<Map<String, Object>> teams,
                                                             List<Map<String, Object>> problems,
                                                             int durationMinutes,
                                                             int freezeMinutes,
                                                             Integer seed) {
        Random rng = seed == null ? new Random() : new Random(seed);
        int numProblems = problems.size();
        int numTeams = teams.size();
        int freezeStart = durationMinutes - freezeMinutes;

        List<Map<String, Object>> submissions = new ArrayList<>();
        int subIndex = 1;

        // 记录每题最早 AC 时间，用于确保 First-to-Solve（保持与 Python 一致的结构）
        Map<String, Double> firstAcTime = new HashMap<>(); // problem_id -> seconds

        // 约 5% 的队伍完全无提交
        int noSubmitCount = numTeams >= 20 ? Math.max(1, (int) (numTeams * 0.05)) : 0;
        Set<Integer> noSubmitTeams = new HashSet<>(sampleIndices(rng, numTeams, Math.min(noSubmitCount, numTeams)));

        // 约 2-3% 的队伍满分
        int fullSolveCount = Math.max(0, (int) (numTeams * 0.025));
        List<Integer> remainingIndices = new ArrayList<>();
        for (int i = 0; i < numTeams; i++) {
            if (!noSubmitTeams.contains(i)) {
                remainingIndices.add(i);
            }
        }
        Set<Integer> fullSolveTeams = new HashSet<>(
                sample(rng, remainingIndices, Math.min(fullSolveCount, remainingIndices.size())));

        for (int teamIdx = 0; teamIdx < teams.size(); teamIdx++) {
            Map<String, Object> team = teams.get(teamIdx);
            String teamId = String.valueOf(team.get("id"));

            // 完全无提交
            if (noSubmitTeams.contains(teamIdx)) {
                continue;
            }

            // 决定解题数
            int numSolved;
            if (fullSolveTeams.contains(teamIdx)) {
                numSolved = numProblems;
            } else {
                // 正态分布截断，偏向中间值
                double mean = numProblems * 0.45;
                double std = numProblems * 0.25;
                double raw = mean + std * rng.nextGaussian();
                numSolved = Math.max(0, Math.min(numProblems, (int) Math.round(raw)));
            }

            // 随机选择要 AC 的题目
            List<String> allProblemIds = new ArrayList<>();
            for (Map<String, Object> p : problems) {
                allProblemIds.add(String.valueOf(p.get("id")));
            }
            List<String> solvedProblems = sample(rng, allProblemIds, Math.min(numSolved, numProblems));
            Set<String> solvedSet = new HashSet<>(solvedProblems);
            List<String> unsolvedProblems = new ArrayList<>();
            for (String pid : allProblemIds) {
                if (!solvedSet.contains(pid)) {
                    unsolvedProblems.add(pid);
                }
            }

            // 生成 AC 题目的提交
            for (String pid : solvedProblems) {
                // 0~3 次错误提交
                int waCount = randInt(rng, 0, 3);
                // AC 时间：60% 封榜前，40% 封榜后
                String acTime;
                if (rng.nextDouble() < 0.6) {
                    acTime = randomContestTime(1, Math.max(2, freezeStart - 1), rng);
                } else {
                    acTime = randomContestTime(Math.max(1, freezeStart), durationMinutes - 1, rng);
                }

                double acSeconds = contestTimeToSeconds(acTime);

                // 错误提交时间在 AC 之前
                for (int i = 0; i < waCount; i++) {
                    int waMaxSec = Math.max(60, (int) acSeconds - 60);
                    String waTime = randomContestTime(1, waMaxSec / 60, rng);
                    // 确保 WA 时间 < AC 时间
                    if (contestTimeToSeconds(waTime) >= acSeconds) {
                        waTime = randomContestTime(1, Math.max(1, (int) (acSeconds / 60) - 1), rng);
                    }
                    String verdict = ERROR_VERDICTS.get(rng.nextInt(ERROR_VERDICTS.size()));
                    submissions.add(submission(teamId, pid, waTime, verdict, "mock-sub-" + subIndex));
                    subIndex++;
                }

                // AC 提交
                submissions.add(submission(teamId, pid, acTime, "AC", "mock-sub-" + subIndex));
                subIndex++;

                // 更新 first AC 记录
                if (!firstAcTime.containsKey(pid) || acSeconds < firstAcTime.get(pid)) {
                    firstAcTime.put(pid, acSeconds);
                }
            }

            // 生成未 AC 题目的提交（0~2 次错误）
            for (String pid : unsolvedProblems) {
                int attemptCount = randInt(rng, 0, 2);
                for (int i = 0; i < attemptCount; i++) {
                    String t = randomContestTime(1, durationMinutes - 1, rng);
                    String verdict = ERROR_VERDICTS.get(rng.nextInt(ERROR_VERDICTS.size()));
                    submissions.add(submission(teamId, pid, t, verdict, "mock-sub-" + subIndex));
                    subIndex++;
                }
            }
        }

        // 确保 First-to-Solve：每题第一个 AC 时间最早
        ensureFirstToSolve(submissions, problems, rng);

        // 按 contest_time 排序
        submissions.sort(Comparator.comparingDouble(s -> contestTimeToSeconds(String.valueOf(s.get("contest_time")))));

        // 重新编号 submission_id（排序后）
        for (int i = 0; i < submissions.size(); i++) {
            submissions.get(i).put("submission_id", "mock-sub-" + (i + 1));
        }

        return submissions;
    }

    private Map<String, Object> submission(String teamId, String problemId, String contestTime,
                                           String verdict, String submissionId) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("team_id", teamId);
        m.put("problem_id", problemId);
        m.put("contest_time", contestTime);
        m.put("judgement_type_id", verdict);
        m.put("submission_id", submissionId);
        return m;
    }

    /**
     * 确保每题的第一个 AC 提交时间确实是最早的 — 对应 _ensure_first_to_solve。
     * 找到每题所有 AC 提交，将冲突的 AC 推迟一点。
     */
    private void ensureFirstToSolve(List<Map<String, Object>> submissions,
                                    List<Map<String, Object>> problems,
                                    Random rng) {
        for (Map<String, Object> prob : problems) {
            String pid = String.valueOf(prob.get("id"));
            List<Map<String, Object>> acSubs = new ArrayList<>();
            for (Map<String, Object> s : submissions) {
                if (pid.equals(String.valueOf(s.get("problem_id"))) && "AC".equals(s.get("judgement_type_id"))) {
                    acSubs.add(s);
                }
            }
            if (acSubs.isEmpty()) {
                continue;
            }

            // 找到当前最早的 AC
            Map<String, Object> earliest = acSubs.get(0);
            for (Map<String, Object> s : acSubs) {
                if (contestTimeToSeconds(String.valueOf(s.get("contest_time")))
                        < contestTimeToSeconds(String.valueOf(earliest.get("contest_time")))) {
                    earliest = s;
                }
            }
            double earliestSec = contestTimeToSeconds(String.valueOf(earliest.get("contest_time")));

            // 确保没有其他 AC 与它同时间
            for (Map<String, Object> s : acSubs) {
                if (s != earliest && contestTimeToSeconds(String.valueOf(s.get("contest_time"))) <= earliestSec) {
                    // 把冲突的 AC 推迟一点
                    int newSec = (int) earliestSec + randInt(rng, 60, 600);
                    int h = newSec / 3600;
                    int m = (newSec % 3600) / 60;
                    int sec = newSec % 60;
                    int ms = rng.nextInt(1000);
                    s.put("contest_time", String.format("%d:%02d:%02d.%03d", h, m, sec, ms));
                }
            }
        }
    }

    /** 生成随机比赛时间，格式 H:MM:SS.000 — 对应 _random_contest_time */
    private String randomContestTime(int minMinutes, int maxMinutes, Random rng) {
        int totalSeconds = randInt(rng, minMinutes * 60, maxMinutes * 60);
        int hours = totalSeconds / 3600;
        int minutes = (totalSeconds % 3600) / 60;
        int seconds = totalSeconds % 60;
        int millis = rng.nextInt(1000);
        return String.format("%d:%02d:%02d.%03d", hours, minutes, seconds, millis);
    }

    /** 将 H:MM:SS.000 格式转为总秒数，用于排序 — 对应 _contest_time_to_seconds */
    public static double contestTimeToSeconds(String t) {
        if (t == null) {
            return 0;
        }
        String[] parts = t.split(":");
        int h = Integer.parseInt(parts[0]);
        int m = Integer.parseInt(parts[1]);
        String[] secParts = parts[2].split("\\.");
        int s = Integer.parseInt(secParts[0]);
        int ms = secParts.length > 1 ? Integer.parseInt(secParts[1]) : 0;
        return h * 3600.0 + m * 60.0 + s + ms / 1000.0;
    }

    /** 闭区间随机整数 [min, max]（对应 Python random.randint） */
    private static int randInt(Random rng, int min, int max) {
        if (max < min) {
            int t = min;
            min = max;
            max = t;
        }
        return min + rng.nextInt(max - min + 1);
    }

    /** 无放回随机取样（对应 random.sample） */
    private static <T> List<T> sample(Random rng, List<T> source, int k) {
        List<T> copy = new ArrayList<>(source);
        Collections.shuffle(copy, rng);
        return copy.subList(0, Math.min(k, copy.size()));
    }

    /** 从 [0, n) 索引中无放回取样 */
    private static List<Integer> sampleIndices(Random rng, int n, int k) {
        List<Integer> idx = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            idx.add(i);
        }
        return sample(rng, idx, k);
    }
}
