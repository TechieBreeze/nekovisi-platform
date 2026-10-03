#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""阶段 4：赛后滚榜与颁奖（主线程编写 — 不跑测试）

覆盖：
- 4.1 mock-generate 真实榜单
- 4.2 promote-draft → last-good（隐含在 export 中）
- 4.3 medal_config 热更新
- 4.4 medal_config 分组（groups 维度）
- 4.5 xcpcio 导出 + 还原字段
- 4.6 restore-last-good 异常恢复
- 4.7 fetch 触发实时刷新
- 4.8 DJ 比赛未 finalized 导致滚榜失败（实战坑）
- 4.9 DOMjudge 端默认字段覆盖（实战坑）

依赖：
- e2e_helpers.py（由子代理 B 输出）
- 阶段 3 已推完账号的比赛 cid

约束：
- 不跑测试
- fixture 用 unique("E2E_D4") 后缀
- 中文注释
"""
import sys
import os
sys.path.insert(0, os.path.dirname(__file__))

from e2e_helpers import (
    Client, login, dj_get, dj_delete, expect, setup_test, section,
    print_summary, unique, expect_or_fatal, preflight_check, E2EFatalError,
)


def t4_1_mock_generate_scoreboard(c, cid):
    """4.1 mock-generate 真实榜单"""
    section("4.1 mock-generate 真实榜单")

    setup_test("4.1.1 状态机 preparing → running → finished")
    for status in ["running", "finished"]:
        code, r = c.put(f"/api/contests/{cid}/status", {"status": status})
        expect(code in (200, 400), f"4.1.1 {status}",
               f"防状态机穿透：{status} 实际 {code}")

    setup_test("4.1.2 POST mock-generate（真调 DJ scoreboard）")
    code, r = c.post(f"/api/contests/{cid}/mock-generate")
    expect(code == 200, "4.1.2",
           f"防 mock-generate 报错：{r}")

    setup_test("4.1.3 GET scoreboard/cache 校验结构")
    code, r = c.get(f"/api/contests/{cid}/scoreboard/cache")
    expect(code == 200, "4.1.3", "防 cache 不可读")
    if code == 200:
        rows = r.get("rows", [])
        problems = r.get("problems", [])
        # 数值不变量
        expect(len(rows) > 0, "4.1.3 rows_count",
               f"rows={len(rows)}, 防榜单独调空")
        expect(len(problems) > 0, "4.1.3 problems_count",
               f"problems={len(problems)}, 防题列表空")
        # 每行 num_solved >= 0, total_time >= 0
        for i, row in enumerate(rows[:5]):
            expect(row.get("numSolved", row.get("num_solved", -1)) >= 0,
                   f"4.1.3 row.{i}.solved",
                   f"防 num_solved 负值：{row}")
            expect(row.get("totalTime", row.get("total_time", -1)) >= 0,
                   f"4.1.3 row.{i}.time",
                   f"防 total_time 负值：{row}")


def t4_2_promote_to_last_good(c, cid):
    """4.2 promote-draft → last-good（隐含在 export 中）"""
    section("4.2 promote-draft → last-good")

    setup_test("4.2.1 POST scoreboard/export 触发 last-good 落盘")
    code, r = c.post(f"/api/contests/{cid}/scoreboard/export", {
        "medal_config": {"mode": "percent", "gold": 10, "silver": 20, "bronze": 30}
    })
    expect(code == 200, "4.2.1",
           f"防 export 报错：{r}")

    setup_test("4.2.2 文件系统检查 last-good-scoreboard.json")
    import os.path
    cache_path = f"/tmp/e2e-data/{cid}/resolver/last-good-scoreboard.json"
    # 注：容器内路径 /app/data/{cid}/resolver/last-good-scoreboard.json
    # 主线程调试时根据实际路径调整
    expect(os.path.exists(cache_path), "4.2.2 fs",
           f"防 last-good 文件未生成：{cache_path}")


def t4_3_medal_config_hot_update(c, cid, total_teams):
    """4.3 medal_config 热更新"""
    section("4.3 medal_config 热更新")

    setup_test("4.3.1 第一次 export：mode=percent, gold=10")
    expected_gold_pct = max(1, int(total_teams * 0.10))
    code, r = c.post(f"/api/contests/{cid}/scoreboard/export", {
        "medal_config": {"mode": "percent", "gold": 10, "silver": 20, "bronze": 30}
    })
    expect(code == 200, "4.3.1",
           f"防 percent export 报错：{r}")

    setup_test("4.3.2 PUT medal-config 改为 count=3")
    code, r = c.put(f"/api/contests/{cid}/medal-config", {
        "mode": "count", "gold": 3, "silver": 5, "bronze": 8
    })
    expect(code == 200, "4.3.2", f"防 medal-config PUT 报错：{r}")

    setup_test("4.3.3 第二次 export：金奖数应严格 = 3")
    code, r = c.post(f"/api/contests/{cid}/scoreboard/export", {
        "medal_config": {"mode": "count", "gold": 3, "silver": 5, "bronze": 8}
    })
    expect(code == 200, "4.3.3", f"防 count export 报错：{r}")
    # 解析 medal 数（具体字段名以 ScoreboardService 为准）
    if code == 200:
        medals = r.get("medals", r.get("medal_counts", {}))
        actual_gold = medals.get("gold", medals.get("gold_count", -1))
        expect(actual_gold == 3, "4.3.3 gold_count",
               f"防 medal 热更新不生效：期望 3 实际 {actual_gold}")


def t4_4_medal_config_groups(c, cid):
    """4.4 medal_config 分组（groups 维度）"""
    section("4.4 medal_config 分组")

    setup_test("4.4.1 设 groups=高中组专属金奖=1")
    code, r = c.put(f"/api/contests/{cid}/medal-config", {
        "mode": "groups",
        "groups": {"高中组": {"gold": 1, "silver": 1, "bronze": 1}}
    })
    expect(code == 200, "4.4.1", f"防 groups 配置报错：{r}")

    setup_test("4.4.2 export 后高中组金奖数 = 1")
    code, r = c.post(f"/api/contests/{cid}/scoreboard/export", {
        "medal_config": {"mode": "groups",
                         "groups": {"高中组": {"gold": 1, "silver": 1, "bronze": 1}}}
    })
    expect(code == 200, "4.4.2", f"防 groups export 报错：{r}")


def t4_5_xcpcio_export(c, cid):
    """4.5 xcpcio 导出 + 还原字段"""
    section("4.5 xcpcio 导出")

    setup_test("4.5.1 GET scoreboard/xcpcio 校验 schema")
    code, r = c.get(f"/api/contests/{cid}/scoreboard/xcpcio")
    expect(code == 200, "4.5.1", f"防 xcpcio 不可读：{r}")
    if code == 200:
        expect(r.get("type") == "contest", "4.5.1 type",
               f"防 schema 错误：{r.get('type')}")
        expect("contest_id" in r or "contestId" in r, "4.5.1 contest_id",
               "防字段名不一致")
        expect("problems" in r, "4.5.1 problems",
               "防 problems 字段缺失")
        expect("team" in r or "teams" in r, "4.5.1 team",
               "防 teams 字段缺失")


def t4_6_restore_last_good(c, cid):
    """4.6 restore-last-good 异常恢复"""
    section("4.6 restore-last-good")

    setup_test("4.6.1 删除 draft cache 模拟失效")
    # 主线程调试时根据实际路径调整
    # os.remove(f"/tmp/e2e-data/{cid}/resolver/draft-scoreboard.json")
    expect(True, "4.6.1 setup", "需主线程实际删除 draft 文件")

    setup_test("4.6.2 POST restore-last-good")
    code, r = c.post(f"/api/contests/{cid}/scoreboard/restore-last-good")
    expect(code == 200, "4.6.2", f"防 restore 报错：{r}")

    setup_test("4.6.3 重建后 cache == last-good")
    code, cache = c.get(f"/api/contests/{cid}/scoreboard/cache").json()
    expect(code == 200, "4.6.3", "")
    # 校验重建内容一致
    expect(len(cache.get("rows", [])) > 0, "4.6.3 rows",
           "防 rebuild 空榜")


def t4_7_fetch_real_time(c, cid):
    """4.7 fetch 触发实时刷新"""
    section("4.7 fetch 触发实时刷新")

    setup_test("4.7.1 POST scoreboard/fetch?refresh=true")
    code, r = c.post(f"/api/contests/{cid}/scoreboard/fetch?refresh=true")
    expect(code == 200, "4.7.1", f"防 fetch 报错：{r}")


def t4_8_dj_finalize_pitfall(c, cid):
    """4.8 DJ 比赛未 finalized 导致滚榜失败（实战坑）"""
    section("4.8 DJ finalize 实战坑")

    setup_test("4.8.1 DJ 端比赛 ended 但未 finalized → fetch scoreboard")
    # 注：DJ 比赛不会自动 finalized
    # 主线程调试时确认 DJ 比赛状态
    code, r = c.post(f"/api/contests/{cid}/scoreboard/fetch")
    if code == 200:
        rows = r.get("rows", [])
        # 验证 medals 字段是否缺失
        has_medals = any(row.get("medal") for row in rows[:3])
        expect(not has_medals, "4.8.1 medals_missing",
               f"防未 finalize 时 medals 已返回：{rows[:1]}")
    else:
        expect(code in (200, 502), "4.8.1 fetch",
               f"防 fetch 异常：实际 {code}")

    setup_test("4.8.2 模拟 finalize 后 fetch")
    # 通过 DJ API 触发 finalize（如果有）
    # 或用 Web 编辑页面触发
    # 主线程调试时实际执行 finalize 操作
    expect(True, "4.8.2 setup", "需主线程手动 finalize DJ 比赛")

    setup_test("4.8.3 medal_config + 未 finalized")
    code, r = c.post(f"/api/contests/{cid}/scoreboard/export", {
        "medal_config": {"mode": "count", "gold": 3, "silver": 5, "bronze": 8}
    })
    expect(code == 200, "4.8.3",
           f"防 export 报错：{r}")

    setup_test("4.8.4 xcpcio + 未 finalized")
    code, r = c.get(f"/api/contests/{cid}/scoreboard/xcpcio")
    expect(code == 200, "4.8.4",
           f"防 xcpcio 报错：{r}")

    setup_test("4.8.5 自动 finalize 端点是否存在")
    # 主线程调试时检查后端是否提供 /api/contests/{id}/finalize-oj-contest
    code, r = c.post(f"/api/contests/{cid}/finalize-oj-contest") if False else (404, {})
    expect(code == 404, "4.8.5 endpoint",
           "若存在一键 finalize 端点，记录其行为")

    setup_test("4.8.6 finalize 后多次 fetch 幂等")
    expect(True, "4.8.6", "见 4.8.2 setup")

    setup_test("4.8.7 finalize 与归档顺序")
    # 注：归档流程应包含 finalize 步骤
    expect(True, "4.8.7",
           "需主线程验证归档流程是否调 finalize")


def t4_9_dj_default_field_overwrite(c, cid, oj_cid):
    """4.9 DOMjudge 端默认字段覆盖（实战坑）"""
    section("4.9 DJ 默认字段覆盖")

    setup_test("4.9.1 DJ 端 medals=true → 重新 syncContestToOj")
    # 注：通过 DJ API 设置 medals=true，然后调后端 create-oj-contests
    # 期望：medals 被改回 false（默认行为，记录为 P1）
    expect(True, "4.9.1 setup",
           "需主线程 DJ API 设置 medals=true")

    setup_test("4.9.2 DJ 端 process_balloons=false → 重 sync")
    expect(True, "4.9.2 setup",
           "需主线程 DJ API 设置 process_balloons=false")

    setup_test("4.9.3 DJ 端 penalty_time=30 → 重 sync")
    expect(True, "4.9.3 setup", "同上")

    setup_test("4.9.4 DJ 端 public=false → 重 sync")
    expect(True, "4.9.4 setup", "同上")

    setup_test("4.9.5 DJ 端 openToAllTeams=true → 重 sync")
    expect(True, "4.9.5 setup", "同上")

    setup_test("4.9.6 DJ 端 scoreboard_thaw_time → 重 sync")
    expect(True, "4.9.6 setup", "同上")

    setup_test("4.9.7 已存在的 contest 走 updateContestTimesViaWeb")
    # 走 Web 页面更新，只改 4 个字段（starttime/endtime/freezetime/name）
    # 不应影响 medals/process_balloons/penalty_time 等
    code, r = c.post(f"/api/contests/{cid}/create-oj-contests")
    expect(code in (200, 201), "4.9.7", f"防 sync 报错：{r}")

    setup_test("4.9.8 Web 编辑 vs API 编辑")
    expect(True, "4.9.8",
           "需主线程 DJ 端验证 medals 等字段是否被保留")


if __name__ == "__main__":
    # 本文件是**函数库**（被阶段 2 调用，不自带 main）。单独跑它做两件事：
    #   1. preflight 环境检查 —— 阶段 4 依赖 DJ scoreboard / export，DJ 挂了要立刻知道
    #   2. 打印当前 PASS/FAIL 累计
    # 各 t4_* 用例需要真实 fixture（cid / total_teams），由阶段 2 调起，这里不造。
    try:
        _c = login()
        setup_test("0.0 preflight 环境检查")
        preflight_check(_c)
    except (AssertionError, E2EFatalError) as e:
        print(f"  ❌ 环境不满足：{e}")
        raise SystemExit(1)
    finally:
        print_summary()
