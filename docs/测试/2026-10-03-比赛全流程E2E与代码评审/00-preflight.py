#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""E2E 跑前检查（plan 章节 十 前置条件 / 环境准备）。

单独可执行：在跑任何阶段脚本之前先跑这个。它做的事和阶段脚本里的
preflight_check() 完全一致，区别是**先单独跑一次就能确认环境**，而不是
跑到阶段 1 中途才发现 DJ 挂了、白等两分钟。

用法：
    python3 00-preflight.py            # 只检查，不改任何数据
    python3 00-preflight.py --clean    # 额外清理上一轮 E2E_ 前缀残留

失败时的处置（重要，别把环境问题当 bug 报）：
  - 后端不达       → sudo docker ps 看 nekovisi-backend 是否 running
  - DJ 凭据错      → 密码在 ~/domjudge/data/passwords/
  - DJ users 500   → 库里有孤儿 user（删 contest/team 不级联删 user）。
                      用 domjudge-ops skill 的 web delete 配方清理，
                      不要写 SQL（会留更多孤儿）。
  - 无 active OJ   → curl POST /api/oj-configs/ 建一个，base_url 要用
                      http://172.18.0.1:12345（容器内回宿主机，不是 localhost）

退出码：0 = 可开跑；1 = 环境不满足。
"""
import os
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

from e2e_helpers import (  # noqa: E402
    BASE, DJ_BASE, DJ_USER, DJ_PASS,
    E2EFatalError, login, cleanup_previous_round, preflight_check,
)


def main():
    argv = sys.argv[1:]
    do_clean = "--clean" in argv

    print("=" * 72)
    print("E2E preflight —— 开跑前确认环境")
    print(f"  后端 {BASE}")
    print(f"  DOMjudge {DJ_BASE}")
    print("=" * 72)

    print("\n[1/2] 登录后端 ...")
    try:
        c = login()          # login() 内部自建 Client 并已带 cookie
    except (AssertionError, E2EFatalError) as e:
        print(f"  ❌ 后端登录失败 —— 服务没起来或会话鉴权配置变了：{e}")
        return 1

    print("\n[2/2] 逐项检查 ...")
    # preflight_check 内部用 expect_or_fatal，任一项不过就抛 E2EFatalError
    try:
        preflight_check(c)
    except E2EFatalError as e:
        print(f"\n  ❌ 环境不满足：{e}")
        return 1

    if do_clean:
        print("\n[extra] 清理上一轮 E2E_ 残留 ...")
        cleanup_previous_round(c, prefix="E2E_")

    print("\n" + "=" * 72)
    print("✅ 环境就绪，可以按 02 → 03 → 04 → 05 → 06 顺序跑阶段脚本")
    print("=" * 72)
    return 0


if __name__ == "__main__":
    sys.exit(main())
