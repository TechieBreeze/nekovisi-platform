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
import json
import sys
import os
sys.path.insert(0, os.path.dirname(__file__))

from e2e_helpers import (
    Client, login, dj_get, dj_delete, expect, setup_test, section,
    print_summary, unique, expect_or_fatal, preflight_check, E2EFatalError,
    wait_for_push_complete, skip,
)

# 后端 data 目录：容器内 /app/data（CONTESTHELPER_DATA_DIR），
# docker-compose 把 ./data 挂进去，所以宿主机上就是 project/data。
_DATA_DIR_CANDIDATES = (
    os.environ.get("E2E_BACKEND_DATA_DIR"),
    os.path.join(
        os.path.dirname(os.path.dirname(os.path.dirname(
            os.path.dirname(os.path.abspath(__file__))))),
        "project", "data",
    ),
    "/app/data",
)


def resolve_resolver_dir(cid):
    """返回该比赛 resolver 缓存目录的真实路径（已存在的优先）。

    原来 4.2.2 硬编码 `/tmp/e2e-data/{cid}/resolver/` —— 该路径从不存在，
    断言必红，且被当成「后端没落盘 last-good」的证据。
    这里按候选列表探测，返回**实际存在**的那个，避免再次写死路径。
    """
    for base in _DATA_DIR_CANDIDATES:
        if not base:
            continue
        d = os.path.join(base, str(cid), "resolver")
        if os.path.isdir(d):
            return d
    # 都不存在时返回一个显式占位路径，让断言红得「可解释」
    return f"<未找到> /app/data/{cid}/resolver"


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
    if code == 400 and "无题目数据" in str(r):
        # **D 环境限制（不是产品缺陷）**：mock-generate 硬依赖 DJ 侧已有题目。
        # ContestsController.mockGenerate:996-1000 在 raw.problems() 为空时
        # 主动抛 400「比赛无题目数据」—— 这是**刻意的业务前置校验**，
        # 不是异常。本套件同步过去的 DJ 比赛没有任何题目
        # （新建 contest 时不建 problem），所以必定触发。
        # 造题需要 DJ 侧 POST /api/v4/contests/{cid}/problems，
        # 属于 DJ 端 fixture 搭建，本阶段未接入。
        # 判据保留为「只接受 200 或这条明确的 400」——
        # 不能写成 code in (200, 400) 之外任何码都过。
        skip("4.1.2 POST mock-generate",
             f"环境限制：DJ 侧该比赛无题目，mock-generate 按设计返回 400"
             f"「比赛无题目数据」（ContestsController:999-1000 的显式前置校验）。"
             f"需先在 DJ 建题（POST /api/v4/contests/<cid>/problems）才能测；"
             f"实际响应：{r}")
    else:
        expect(code == 200, "4.1.2",
               f"防 mock-generate 报错：{r}")

    setup_test("4.1.3 GET scoreboard/cache 校验结构")
    code, r = c.get(f"/api/contests/{cid}/scoreboard/cache")
    expect(code == 200, "4.1.3", "防 cache 不可读")
    if code == 200:
        rows = r.get("rows", [])
        problems = r.get("problems", [])
        # 4.1.2 若因「无题目」skip，cache 里必然也没有 rows/problems
        # —— 那不是「榜单独调空」，是上游压根没数据。分开判，
        # 免得把同一个环境限制重复计成两个缺陷。
        if problems:
            expect(len(rows) > 0, "4.1.3 rows_count",
                   f"rows={len(rows)}, 防榜单独调空（有题目却无队伍行）")
        else:
            skip("4.1.3 rows_count / problems_count",
                 f"无题目数据（problems={len(problems)}，rows={len(rows)}）"
                 f"→ 与 4.1.2 同源的环境限制，非「榜单独调空」缺陷")
            rows = []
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
    # 用 post_binary：export 返回 .xlsx（PK\x03\x04 魔数），
    # 走 JSON 客户端会抛 utf-8 decode 错误，误报成「后端导出坏了」。
    code, r = c.post_binary(f"/api/contests/{cid}/scoreboard/export", {
        "medal_config": {"mode": "percent", "gold": 10, "silver": 20, "bronze": 30}
    })
    expect(code == 200, "4.2.1 export 返回 200", f"实际 {code}")
    expect(code == 200 and isinstance(r, bytes) and r[:2] == b"PK",
           "4.2.1b 拿到真 xlsx（PK 魔数）",
           f"len={len(r) if isinstance(r, bytes) else 'N/A'}, head={bytes(r[:4]) if isinstance(r,bytes) else r}")

    setup_test("4.2.2 文件系统检查 last-good-scoreboard.json")
    # **测试脚本 bug（已修）**：路径原来硬编码成 `/tmp/e2e-data/{cid}/...`，
    # 那条路径**从不存在**（连 /tmp/e2e-data 目录都没有）—— 注释里还写着
    # 「主线程调试时根据实际路径调整」，一直没调。于是这条必红，
    # 看着像「后端没落盘 last-good」。
    # 真实落盘位置由 AppProperties.dataDir 决定（CONTESTHELPER_DATA_DIR，
    # docker-compose 映射为 /app/data → 宿主机 project/data）。
    # 实测：cid=113 时真实文件在
    #   project/data/113/resolver/{draft-scoreboard.json, draft-event-feed.ndjson,
    #                             scoreboard-cache-meta.json}
    resolver_dir = resolve_resolver_dir(cid)
    cache_path = f"{resolver_dir}/last-good-scoreboard.json"
    draft_path = f"{resolver_dir}/draft-scoreboard.json"
    has_draft = os.path.exists(draft_path)
    has_last_good = os.path.exists(cache_path)
    print(f"  📝 [4.2.2 观察] resolver 目录={resolver_dir}，"
          f"draft 存在={has_draft}，last-good 存在={has_last_good}")
    if not has_draft:
        # last-good 的**唯一**来源是 resolver 把 draft 晋升
        # （ResolverService:704 promoteDraftToLastGood）。
        # 没有 draft 就不可能有 last-good —— 这时红着没有意义，
        # 那是在测「4.1.2 mock-generate 产没产出数据」的二次方。
        skip("4.2.2 文件系统检查 last-good-scoreboard.json",
             f"前置缺失：无 draft 可晋升（{draft_path} 不存在）。"
             f"last-good 由 resolver 从 draft 晋升而来，"
             f"本轮 4.1.2 mock-generate 因 DJ 侧无题目被 skip → 没有产出 draft。"
             f"待 DJ 端建题后本用例才可测。")
    else:
        expect(has_last_good, "4.2.2 fs",
               f"防 last-good 文件未生成：{cache_path}"
               f"（draft 存在={has_draft}；draft 有而 last-good 无，"
               f"说明 resolver 未晋升 —— 那才是真的晋升失败）")


def t4_3_medal_config_hot_update(c, cid, total_teams):
    """4.3 medal_config 热更新"""
    section("4.3 medal_config 热更新")

    setup_test("4.3.1 第一次 export：mode=percent, gold=10")
    expected_gold_pct = max(1, int(total_teams * 0.10))
    code, r = c.post_binary(f"/api/contests/{cid}/scoreboard/export", {
        "medal_config": {"mode": "percent", "gold": 10, "silver": 20, "bronze": 30}
    })
    expect(code == 200, "4.3.1",
           f"防 percent export 报错：{r}")

    setup_test("4.3.2 PUT medal-config 改为 count=3")
    code, r = c.put(f"/api/contests/{cid}/medal-config", {
        "mode": "count", "gold": 3, "silver": 5, "bronze": 8
    })
    expect(code == 200, "4.3.2", f"防 medal-config PUT 报错：{r}")

    setup_test("4.3.3 medal_config 热更新后 xcpcio 反映新值")
    # 原来这里对 export 的返回做 r.get("medals") —— 但 export 返回的是 **.xlsx 二进制**
    # （PK\x03\x04 开头），压根没有 JSON 可读，必然 AttributeError。
    # 奖牌数要读 GET /scoreboard/xcpcio 的 config.medal（实测
    # {"gold":3,"silver":5,"bronze":8}），那才是结构化出口。
    code, r = c.get(f"/api/contests/{cid}/scoreboard/xcpcio")
    expect(code == 200, "4.3.3 xcpcio 可读", f"实际 {code}：{str(r)[:100]}")
    if code == 200 and isinstance(r, dict):
        medal = (r.get("config") or {}).get("medal") or {}
        expect(medal.get("gold") == 3 and medal.get("silver") == 5 and medal.get("bronze") == 8,
               "4.3.3b medal_config 热更新已生效",
               f"期望 gold=3/silver=5/bronze=8，实际 {medal}（防热更新不生效）")


def t4_4_medal_config_groups(c, cid):
    """4.4 medal_config 分组（groups 维度）"""
    section("4.4 medal_config 分组")

    setup_test("4.4.1 设 groups=高中组专属金奖=1")
    code, r = c.put(f"/api/contests/{cid}/medal-config", {
        "mode": "groups",
        "groups": {"高中组": {"gold": 1, "silver": 1, "bronze": 1}}
    })
    expect(code == 200, "4.4.1", f"防 groups 配置报错：{r}")

    setup_test("4.4.2 groups 配置写入后 xcpcio 可读且 medal 存在")
    code, r = c.get(f"/api/contests/{cid}/scoreboard/xcpcio")
    expect(code == 200, "4.4.2 xcpcio 可读", f"实际 {code}：{str(r)[:100]}")
    if code == 200 and isinstance(r, dict):
        medal = (r.get("config") or {}).get("medal")
        expect(medal is not None, "4.4.2b config.medal 存在",
               f"实际 {medal}（groups 模式下也应有 medal 字段）")


def t4_5_xcpcio_export(c, cid):
    """4.5 xcpcio 导出 + 还原字段"""
    section("4.5 xcpcio 导出")

    setup_test("4.5.1 GET scoreboard/xcpcio 校验 schema")
    code, r = c.get(f"/api/contests/{cid}/scoreboard/xcpcio")
    expect(code == 200, "4.5.1", f"防 xcpcio 不可读：{str(r)[:120]}")
    # 真实 schema（实测）：{"config": {...}, "runs": [...], "teams": {...}}
    # 原断言查的是 type / contest_id / problems / team —— 这四个字段**都不存在**，
    # 是照着别的接口（或 XCPCIO 官方格式）凭空写的。四条必红。
    if code == 200 and isinstance(r, dict):
        for k in ("config", "teams", "runs"):
            expect(k in r, f"4.5.1 顶层含 {k}",
                   f"实际 keys={sorted(r.keys())}（XCPCIO 三段式）")
        cfg = r.get("config") or {}
        expect(isinstance(cfg, dict) and "contest_name" in cfg, "4.5.1b config.contest_name",
               f"实际 config={str(cfg)[:120]}")
        expect(isinstance(r.get("teams"), dict), "4.5.1c teams 是对象（id→team）",
               f"实际 type={type(r.get('teams')).__name__}")
        expect(isinstance(r.get("runs"), list), "4.5.1d runs 是数组",
               f"实际 type={type(r.get('runs')).__name__}")


def t4_6_restore_last_good(c, cid):
    """4.6 restore-last-good 异常恢复"""
    section("4.6 restore-last-good")

    setup_test("4.6.1 删除 draft cache 模拟失效")
    # 主线程调试时根据实际路径调整
    # os.remove(f"/tmp/e2e-data/{cid}/resolver/draft-scoreboard.json")
    skip("4.6.1 删除 draft 文件", "未实现：需直接操作后端 scoreboard 目录")

    setup_test("4.6.2 POST restore-last-good")
    # **C fixture 问题（已修）**：restore-last-good 的前提是「存在 last-good」。
    # last-good 由 resolver 把 draft 晋升而来（ResolverService:704
    # promoteDraftToLastGood），而本套件的 4.1.2 mock-generate 已被显式
    # skip（DJ 侧无题目）→ 从来没产出过 draft → 4.2 的 last-good 自然也不存在。
    # 于是 restore 必然回 400「无可用的上次成功数据」——
    # 这不是「restore 报错」，是**上游没数据**。原判据直接
    # `expect(code == 200)` 把 fixture 缺失误报成后端异常。
    # 现在先检查 last-good 是否真的存在，再决定测不测。
    resolver_dir = resolve_resolver_dir(cid)
    last_good = os.path.join(resolver_dir, "last-good-scoreboard.json")
    has_last_good = os.path.exists(last_good)
    code_r, r_r = c.post(f"/api/contests/{cid}/scoreboard/restore-last-good")
    if not has_last_good:
        if code_r in (400, 404) and "无可用的上次成功数据" in str(r_r):
            skip("4.6.2 POST restore-last-good",
                 f"fixture 缺失：无 last-good 可恢复（{last_good}）。"
                 f"last-good 需由 resolver 从 draft 晋升产生；"
                 f"本轮 4.1.2 mock-generate 因 DJ 侧无题目而未产出 draft，"
                 f"整条 draft→last-good→restore 链都无输入。"
                 f"实际响应：{code_r} {str(r_r)[:120]}")
        else:
            # 没有 last-good 却返回别的码 —— 那是真异常，不该被 skip 掩盖
            expect(False, "4.6.2 restore",
                   f"无 last-good 文件（{last_good}）却返回 {code_r}："
                   f"{str(r_r)[:120]}（期望 400/404「无可用的上次成功数据」）")
    else:
        # 有 last-good 还 restore 失败 → 这才是真缺陷
        expect(code_r == 200, "4.6.2",
               f"防 restore 报错（last-good 文件存在：{last_good}）：{code_r}：{str(r_r)[:120]}")

        setup_test("4.6.3 重建后 cache == last-good")
        code_c, cache = c.get(f"/api/contests/{cid}/scoreboard/cache")
        expect(code_c == 200, "4.6.3", "")
        # 校验重建内容一致
        expect(len((cache or {}).get("rows", [])) > 0, "4.6.3 rows",
               "防 rebuild 空榜")


def t4_7_fetch_real_time(c, cid):
    """4.7 fetch 触发实时刷新"""
    section("4.7 fetch 触发实时刷新")

    setup_test("4.7.1 POST scoreboard/fetch?refresh=true")
    code, r = c.post(f"/api/contests/{cid}/scoreboard/fetch?refresh=true")
    expect(code == 200, "4.7.1", f"防 fetch 报错：{r}")


def t4_8_dj_finalize_pitfall(c, cid, oj_cid=None):
    """4.8 DJ 比赛未 finalized 导致滚榜失败（实战坑）"""
    section("4.8 DJ finalize 实战坑")

    setup_test("4.8.1 DJ 端比赛 ended 但未 finalized → fetch scoreboard")
    # 注：DJ 比赛不会自动 finalized
    # 主线程调试时确认 DJ 比赛状态
    code, r = c.post(f"/api/contests/{cid}/scoreboard/fetch")
    if code == 200:
        rows = r.get("rows", [])
        # **待决策项，不判对错**：原断言写成 `expect(not has_medals, ...)`，
        # 那是把「未 finalize 时 medals 缺失」这个现象**钉成期望值** ——
        # 一旦后端把 medals 正确算出来（变成 200/有 medals），测试反而变红，
        # 奖励 bug 存在。判据双向都过同样是恒真，掩盖问题。
        # 所以这里只**记录实际行为**（print 观察值），断言只断「拿到了结构化 rows」。
        has_medals = any(row.get("medal") for row in rows[:3])
        medal_names = [row.get("medal") for row in rows[:3]]
        print(f"  📝 [4.8.1 观察] rows={len(rows)}，前 3 行 medal={medal_names}，"
              f"has_medals={has_medals}")
        print(f"     → 待产品确认：DJ 比赛未 finalized 时后端是否应当补算 medals。"
              f"当前实测 has_medals={has_medals}（medals 缺失或存在都不判红）")
        expect(isinstance(rows, list), "4.8.1 fetch 返回结构化 rows",
               f"防 fetch 返回体形状漂移：type={type(rows).__name__}")
    else:
        expect(code == 502, "4.8.1 fetch",
               f"非 200 分支里只剩「必须是 502」一种可能（DJ 上游不可达）；"
               f"实际 {code}：{str(r)[:100]}")

    setup_test("4.8.2 模拟 finalize 后 fetch")
    # 通过 DJ API 触发 finalize（如果有）
    # 或用 Web 编辑页面触发
    # 主线程调试时实际执行 finalize 操作
    skip("4.8.2 DJ 手动 finalize", "未实现：DJ finalize 无 API，只能走 Web 端点")

    setup_test("4.8.3 medal_config + 未 finalized")
    code, r = c.post_binary(f"/api/contests/{cid}/scoreboard/export", {
        "medal_config": {"mode": "count", "gold": 3, "silver": 5, "bronze": 8}
    })
    expect(code == 200, "4.8.3",
           f"防 export 报错：{r}")

    setup_test("4.8.4 xcpcio + 未 finalized")
    code, r = c.get(f"/api/contests/{cid}/scoreboard/xcpcio")
    expect(code == 200, "4.8.4",
           f"防 xcpcio 报错：{r}")

    setup_test("4.8.5 自动 finalize 端点是否存在")
    # 真发请求。原来写 `c.post(...) if False else (404, {})` —— c.post 永不执行，
    # code 恒为 404，端点存在与否都判 PASS，是纯假绿。
    #
    # **判据不能简单写 ==404**：实测 Spring 对**任意**未注册的 POST 子路径都返回
    # 405（POST /api/contests/96/zzz-nonexistent-xyz → 405，GET 同路径 → 404），
    # 因为 /api/contests/{id} 上有 PUT/GET 映射，Spring 判定「路径存在但方法不符」。
    # 所以 finalize-oj-contest 实测也是 405，不是 404。
    #
    # 正确的判据是**与对照路径同码**：拿一个确定不存在的随机子路径做 control，
    # 断言两者响应码一致 → 证明 finalize-oj-contest 确实没有注册处理器。
    # 若后端将来加了一键 finalize 端点（返回 200），本用例会红，提醒改成记录其行为。
    _c_ctrl, _r_ctrl = c.post(f"/api/contests/{cid}/zzz-no-such-endpoint-probe")
    code, r = c.post(f"/api/contests/{cid}/finalize-oj-contest")
    print(f"  📝 [4.8.5 观察] finalize-oj-contest → {code}：{str(r)[:80]}；"
          f"对照未知子路径 → {_c_ctrl}（同码即证明该端点未注册）")
    expect(code == _c_ctrl, "4.8.5 endpoint 未注册",
           f"期望与对照未知路径同码（{_c_ctrl}），实际 {code}：{str(r)[:100]}。"
           f"同码说明 finalize-oj-contest 没有独立处理器（Spring 对未注册 POST 子路径"
           f"一律 405）。若这里红了，说明后端新增了一键 finalize 端点，"
           f"本用例应改为记录其行为")

    setup_test("4.8.6 finalize 后多次 fetch 幂等")
    skip("4.8.6 finalize 后多次 fetch 幂等", "依赖 4.8.2，未实现")

    setup_test("4.8.7 归档流程是否调 DJ finalize")
    # 可真测：归档后查 DJ 侧该 contest 的 ended/finalized 标志。
    # 这记录的是**实际行为**（plan 12.5 已把「DJ 不自动 finalize」列为环境限制），
    # 所以不判对错，只断言"我们确实查到了状态"，避免又写成恒真。
    if oj_cid:
        # **真 bug（已修）**：原来用 `str(x.get("cid")) == str(oj_cid)` 匹配 DJ 列表，
        # 但后端 Contest.oj_contest_id 存的是 DJ 的 **shortname**（= contest.prefix），
        # 不是 DJ 的数字 cid。实测 oj_contest_id="SB047514"，DJ 对象里
        # cid=92 / id="SB047514" / shortname="SB047514" —— 拿 "SB047514" 去比 92
        # 永远匹配不上，于是 4.8.7 恒红。这是测试脚本的取值/匹配 bug，不是产品缺陷。
        # 改成三重匹配（id / shortname / cid 都试），任一命中即可。
        d = dj_get("/api/v4/contests")
        hit = next(
            (x for x in (d or [])
             if str(x.get("cid")) == str(oj_cid)
             or str(x.get("id")) == str(oj_cid)
             or str(x.get("shortname")) == str(oj_cid)),
            None,
        )
        expect(hit is not None, "4.8.7 能在 DJ 查到该比赛",
               f"oj_contest_id={oj_cid}（后端存的是 DJ shortname，按 id/shortname/cid "
               f"三重匹配；查不到则后续断言无意义）")
        if hit and isinstance(hit, dict):
            # 原来断 `"ended" in hit or "start_time" in hit` —— DJ contest 对象里
            # start_time 几乎必然存在，这个判据实际上恒真，测不到 finalize 状态。
            # DJ 9.0 的 contest 对象**没有 finalized/ended 布尔字段**（只有
            # start_time / end_time / freeze_time 等时间轴字段），所以「是否
            # finalized」无法从该对象直接读出 —— 这是 DJ API 的能力边界，
            # 显式 skip 并说明，不拿恒真断言冒充覆盖。
            keys = sorted(hit.keys())
            finalize_ish = [k for k in keys
                            if "final" in k.lower() or "end" in k.lower()]
            print(f"  📝 [4.8.7 观察] DJ contest keys={keys}")
            print(f"     → finalize 相关字段={finalize_ish}；"
                  f"DJ 9.0 不暴露 finalized 布尔，无法据此判定归档是否 finalize 了比赛")
            skip("4.8.7b DJ 侧 finalized 状态可判定",
                 f"DJ 9.0 /api/v4/contests 无 finalized 布尔字段，"
                 f"仅能读到时间轴字段；实际 keys={keys[:8]}。"
                 f"要判定「归档后 DJ 是否 finalized」需走 DJ Web 端点"
                 f"POST /jury/contests/<cid>/edit（domjudge-ops skill 有配方），本阶段未接入")
    else:
        skip("4.8.7 归档 finalize", "比赛未同步到 DJ")


def t4_9_dj_default_field_overwrite(c, cid, oj_cid):
    """4.9 DOMjudge 端默认字段覆盖（实战坑）"""
    section("4.9 DJ 默认字段覆盖")

    setup_test("4.9.1 DJ 端 medals=true → 重新 syncContestToOj")
    # 期望：medals 被改回 false（默认行为，记录为 P1）
    # 未实现：DJ 的 POST /api/contests 不接受字段更新（只会整场覆盖或报
    # "shortname already used"），改字段必须走 Web 端点 POST /jury/contests/<cid>/edit
    # 或 Web session 模拟。这套 Web 配方在 domjudge-ops skill 里有，但本阶段
    # 尚未接入 —— 标为 skip 而不是 expect(True)（后者会假绿计入 PASS）。
    skip("4.9.1 DJ 端改 medals", "未实现：需 DJ Web 端点改字段，尚未接入")

    setup_test("4.9.2 DJ 端 process_balloons=false → 重 sync")
    # 未实现：DJ 的 POST /api/contests 不接受字段更新（只会整场覆盖或报
    # "shortname already used"），改字段必须走 Web 端点 POST /jury/contests/<cid>/edit
    # 或 Web session 模拟。这套 Web 配方在 domjudge-ops skill 里有，但本阶段
    # 尚未接入 —— 标为 skip 而不是 expect(True)（后者会假绿计入 PASS）。
    skip("4.9.2 DJ 端改 process_balloons", "未实现：需 DJ Web 端点改字段，尚未接入")

    setup_test("4.9.3 DJ 端 penalty_time=30 → 重 sync")
    # 未实现：DJ 的 POST /api/contests 不接受字段更新（只会整场覆盖或报
    # "shortname already used"），改字段必须走 Web 端点 POST /jury/contests/<cid>/edit
    # 或 Web session 模拟。这套 Web 配方在 domjudge-ops skill 里有，但本阶段
    # 尚未接入 —— 标为 skip 而不是 expect(True)（后者会假绿计入 PASS）。
    skip("4.9.3 DJ 端改 penalty_time", "未实现：需 DJ Web 端点改字段，尚未接入")

    setup_test("4.9.4 DJ 端 public=false → 重 sync")
    # 未实现：DJ 的 POST /api/contests 不接受字段更新（只会整场覆盖或报
    # "shortname already used"），改字段必须走 Web 端点 POST /jury/contests/<cid>/edit
    # 或 Web session 模拟。这套 Web 配方在 domjudge-ops skill 里有，但本阶段
    # 尚未接入 —— 标为 skip 而不是 expect(True)（后者会假绿计入 PASS）。
    skip("4.9.4 DJ 端改 public", "未实现：需 DJ Web 端点改字段，尚未接入")

    setup_test("4.9.5 DJ 端 openToAllTeams=true → 重 sync")
    # 未实现：DJ 的 POST /api/contests 不接受字段更新（只会整场覆盖或报
    # "shortname already used"），改字段必须走 Web 端点 POST /jury/contests/<cid>/edit
    # 或 Web session 模拟。这套 Web 配方在 domjudge-ops skill 里有，但本阶段
    # 尚未接入 —— 标为 skip 而不是 expect(True)（后者会假绿计入 PASS）。
    skip("4.9.5 DJ 端改 openToAllTeams", "未实现：需 DJ Web 端点改字段，尚未接入")

    setup_test("4.9.6 DJ 端 scoreboard_thaw_time=null → 重 sync")
    # 未实现：DJ 的 POST /api/contests 不接受字段更新（只会整场覆盖或报
    # "shortname already used"），改字段必须走 Web 端点 POST /jury/contests/<cid>/edit
    # 或 Web session 模拟。这套 Web 配方在 domjudge-ops skill 里有，但本阶段
    # 尚未接入 —— 标为 skip 而不是 expect(True)（后者会假绿计入 PASS）。
    skip("4.9.6 DJ 端改 scoreboard_thaw_time", "未实现：需 DJ Web 端点改字段，尚未接入")

    setup_test("4.9.7 已存在的 contest 走 updateContestTimesViaWeb")
    # 走 Web 页面更新，只改 4 个字段（starttime/endtime/freezetime/name）
    # 不应影响 medals/process_balloons/penalty_time 等
    code, r = c.post(f"/api/contests/{cid}/create-oj-contests")
    expect(code in (200, 201), "4.9.7", f"防 sync 报错：{r}")

    setup_test("4.9.8 Web 编辑 vs API 编辑")
    # 依赖 4.9.1-4.9.6（需先在 DJ 端改字段再对比），同样未接入
    skip("4.9.8 Web 编辑 vs API 编辑", "未实现：依赖 4.9.1-4.9.6")


def _load_fixture():
    """读阶段 2 落盘的 fixture。"""
    p = os.path.join(os.path.dirname(os.path.abspath(__file__)), ".e2e_fixture.json")
    if not os.path.exists(p):
        return None
    with open(p, encoding="utf-8") as f:
        return json.load(f)


def main():
    """阶段 4 独立入口。此前本文件没有 main，单独跑只能做 preflight，
    9 个 t4_* 用例全都不执行 —— 与阶段 3 同样的"0/0 假绿"。
    依赖阶段 2 的 fixture；阶段 3 会把该比赛推到 archived 并触发 cleanup，
    所以这里自己建一个独立的 finished 比赛来测滚榜/颁奖。"""
    setup_test("0.0 fixture 可用（依赖阶段 2 落盘）")
    fx = _load_fixture()
    expect_or_fatal(fx is not None, "fixture_ok",
                    "找不到 .e2e_fixture.json —— 请先跑 03-阶段2 生成 fixture")
    # 阶段 4 自建报名表，所以不依赖 fid 是否还在；但要确认 oj_config 仍有效
    _p = login()
    _oc, _ocfg = _p.get(f"/api/oj-configs/{fx['oj_id']}")
    expect_or_fatal(_oc == 200, "fixture 的 oj_config 仍存在",
                    f"oj_id={fx['oj_id']} → {_oc}，请重跑 03-阶段2 重新生成")
    c = login()
    setup_test("0.1 preflight 环境检查")
    # clean=False：消费上游 fixture，不清理
    preflight_check(c, clean=False)
    oj_id = fx["oj_id"]

    # 自建报名表：不能复用阶段 2 的 fid —— 阶段 3 把比赛推到 archived 时触发的
    # cleanup 会连带删掉报名表（实测此时 createContest 报「关联的报名表不存在」）。
    setup_test("0.1b 自建报名表（不复用阶段 2 的 fid）")
    code, form = c.post("/api/registrations/forms", {
        "name": f"SB-FORM-{fx['suffix'][-6:]}",
        "fields": [{"key": "name", "type": "text", "label": "姓名", "required": True},
                   {"key": "school", "type": "text", "label": "学校", "required": True},
                   {"key": "group", "type": "text", "label": "组别", "required": True}],
    })
    fid = form.get("id") if isinstance(form, dict) else None
    expect(code in (200, 201) and fid, "0.1b 报名表创建", f"实际 {code}：{str(form)[:100]}")
    if not fid:
        # 早退也要走汇总 + 非零退出：上面 expect 已记 FAIL，裸 return 会
        # 让 Python 隐式 exit 0 —— 又是「建表失败但报绿」。
        sys.exit(1 if print_summary("阶段 4 赛后滚榜与颁奖") else 0)
    for i in range(10):
        c.post(f"/api/registrations/forms/{fid}/records",
               {"data": {"name": f"滚榜选手{i:02d}", "school": f"学校{i%3}", "group": "本科组"}})

    # 自建一个比赛（阶段 3 已把 fixture 那场推到 archived，不适合再测）
    setup_test("0.2 自建比赛用于滚榜/颁奖")
    code, ct = c.post("/api/contests/", {
        "name": f"SB-E2E_{fx['suffix'][-6:]}",
        "prefix": f"SB{fx['suffix'][-6:]}",
        "form_id": fid,
        "oj_config_id": oj_id,
        "start_time": "2026-12-15 09:00:00",
        "duration": "5:00:00",
    })
    cid = ct.get("id") if isinstance(ct, dict) else None
    expect(code in (200, 201) and cid, "0.2 比赛创建", f"实际 {code}：{str(ct)[:120]}")
    if not cid:
        sys.exit(1 if print_summary("阶段 4 赛后滚榜与颁奖") else 0)
    print(f"  → cid={cid}\n")

    # 灌数据：generate + push，让 DJ 侧真有队伍，奖牌计算才有意义
    setup_test("0.3 generate-accounts + push-to-oj")
    code, r = c.post(f"/api/contests/{cid}/generate-accounts")
    n_gen = (r or {}).get("generated_count", 0) if isinstance(r, dict) else 0
    expect(code == 200 and n_gen > 0, "0.3 generate-accounts",
           f"实际 {code}，generated_count={n_gen}")
    code, r = c.post(f"/api/contests/{cid}/push-to-oj?account_type=contest")
    expect(code in (200, 400), "0.3 push 启动", f"实际 {code}：{str(r)[:100]}")
    if code == 200:
        # **修法（真 bug，非环境问题）**：发起用 account_type=contest，
        # 轮询却用 wait_for_push_complete 的默认 "all" —— 查的是另一个 task key
        # （PushTaskService.taskKey = contestId+":"+accountType），拿到的是
        # computeIfAbsent 新建的空任务 → status 恒 idle。原判据 ==completed 于是假红。
        st = wait_for_push_complete(c, cid, account_type="contest", timeout=90)
        expect(st.get("status") == "completed", "0.3 push 完成",
               f"实际 {st.get('status')} success={st.get('success')} "
               f"（account_type 与发起时一致=contest）")

    _cc, cfull = c.get(f"/api/contests/{cid}")
    total_teams = cfull.get("account_count") or n_gen or 1
    oj_cid = cfull.get("oj_contest_id")
    print(f"  → total_teams={total_teams} oj_contest_id={oj_cid}\n")

    # ── 9 个用例依次跑 ──
    t4_1_mock_generate_scoreboard(c, cid)
    t4_2_promote_to_last_good(c, cid)
    t4_3_medal_config_hot_update(c, cid, total_teams)
    t4_4_medal_config_groups(c, cid)
    t4_5_xcpcio_export(c, cid)
    t4_6_restore_last_good(c, cid)
    t4_7_fetch_real_time(c, cid)
    if oj_cid:
        t4_8_dj_finalize_pitfall(c, cid, oj_cid)
        t4_9_dj_default_field_overwrite(c, cid, oj_cid)
    else:
        expect(False, "4.8/4.9", f"比赛未同步到 DJ（oj_contest_id={oj_cid}），无法测 DJ 侧用例")

    # 退出码：print_summary 返回 FAIL 数。有 FAIL 必须非零退出。
    sys.exit(1 if print_summary("阶段 4 赛后滚榜与颁奖") else 0)


if __name__ == "__main__":
    main()
