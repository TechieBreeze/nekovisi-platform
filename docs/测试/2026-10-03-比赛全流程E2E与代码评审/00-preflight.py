#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""E2E 跑前检查（plan 章节 十 前置条件 / 环境准备）。

单独可执行：在跑任何阶段脚本之前先跑这个。它做的事和阶段脚本里的
preflight_check() 完全一致，区别是**先单独跑一次就能确认环境**，而不是
跑到阶段 1 中途才发现 DJ 挂了、白等两分钟。

用法：
    python3 00-preflight.py            # **只读**：只检查环境，不删任何数据
    python3 00-preflight.py --clean    # 检查 + 额外清理上一轮 E2E_ 前缀残留

⚠️ --clean 会**删除**库中所有 name 含 `E2E_` 的比赛 / 机房 / 报名表，
   包括当前这一轮正在复用、且写进 .e2e_fixture.json 的那些。只想确认环境
   就**不要**加 --clean。（正因如此，preflight_check() 的 clean 参数默认是
   False：不传参数永远不删，删除必须显式 opt-in。）
   清理只按 `E2E_` 子串匹配，不碰你自己的业务数据；删完会回读复查，
   失败条数和残留清单会直接打出来。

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
    E2EFatalError, login, preflight_check,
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
    # preflight_check 内部用 expect_or_fatal，任一项不过就抛 E2EFatalError。
    #
    # clean 必须**显式**传。之前这里是 `preflight_check(c)`，而 preflight_check
    # 的默认值是 clean=True —— 于是这个「只检查，不改任何数据」的脚本实际上
    # 无条件删掉了上一轮全部 E2E_ fixture，注释里的 --clean 随后又清一次（重复）。
    # 现在 preflight_check 默认 clean=False，且这里把意图写死在代码里：
    # 加 --clean 才删，不加就只读。
    try:
        preflight_check(c, clean=do_clean)
    except E2EFatalError as e:
        print(f"\n  ❌ 环境不满足：{e}")
        return 1

    if do_clean:
        print("\n  （上面 [preflight] 段的 [cleanup] 报告就是本次 --clean 的执行结果）")
    else:
        print("\n  未加 --clean：本次**没有删除任何数据**。"
              "上一轮 E2E_ fixture（如 .e2e_fixture.json 指向的 fid/cid）仍然在。")

    print("\n" + "=" * 72)
    print("✅ 环境就绪，可以按 02 → 03 → 04 → 05 → 06 顺序跑阶段脚本")
    print("=" * 72)
    return 0


if __name__ == "__main__":
    sys.exit(main())
