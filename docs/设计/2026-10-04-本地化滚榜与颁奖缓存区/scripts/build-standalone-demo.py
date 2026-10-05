"""从 resolverKernel.ts 重新生成单文件演示 HTML。

不复用手工剥 TS 的旧产物 —— 那个转换过程出过两次事故（`cur: null` 被当类型
标注删掉、`querySelector<T>` 泛型残留）。这里改成「构建后转换」：
先让 esbuild（Vite 自带）把 .ts 编译成 JS，再内联。
"""
import pathlib
import re
import subprocess
import sys

FE = pathlib.Path("/home/ubuntu/projects/nekovisi-platform/project/frontend-vue")
ROLL = FE / "src/components/rollcall"
DEMO = pathlib.Path(
    "/home/ubuntu/projects/nekovisi-platform/docs/设计/"
    "2026-10-04-本地化滚榜与颁奖缓存区/rollcall-standalone-demo.html")
DATA = pathlib.Path(
    "/home/ubuntu/projects/icpc-resolver-clone/_assets/contest-data.json")

ESBUILD = FE / "node_modules/.bin/esbuild"


def build_js() -> str:
    """用 esbuild 把 resolverKernel.ts 编译成 ES2020 JS。"""
    r = subprocess.run(
        [str(ESBUILD), str(ROLL / "resolverKernel.ts"),
         "--format=iife", "--global-name=ResolverKernel",
         "--target=es2020", "--loader:.ts=ts"],
        capture_output=True, text=True, cwd=str(FE))
    if r.returncode != 0:
        print(r.stderr[:3000], file=sys.stderr)
        raise SystemExit("esbuild 失败")
    js = r.stdout
    # iife 形式会挂到 globalThis.ResolverKernel；取出 mountResolverKernel
    return js


def main():
    js = build_js()
    css = (ROLL / "resolver.css").read_text(encoding="utf-8")
    data = DATA.read_text(encoding="utf-8")

    # 单文件版：作用域从 .resolver-root 换成 #stage（无宿主应用）
    css = css.replace(".resolver-root", "#stage")
    css = re.sub(r"#stage\s+#stage", "#stage", css)
    # html/body 规则：单文件版 body 是真的 body
    css = css.replace("#stage{height:100%}", "html,body{height:100%}")
    css = css.replace("#stage body{height:100%}", "html,body{height:100%}")

    html = f"""<!DOCTYPE html>
<html lang="zh-CN">
<head>
<meta charset="utf-8">
<title>ICPC Resolver 滚榜播放台 — nekovisi 单文件演示</title>
<style>
{css}
html,body{{margin:0;height:100%;background:#000;overflow:hidden}}
</style>
</head>
<body>
<div id="stage"></div>
<script>
const DEMO_DATA = {data};
</script>
<script>
{js}
</script>
<script>
const kern = ResolverKernel.mountResolverKernel(
  document.getElementById('stage'), DEMO_DATA,
  {{ showHud: true, initialView: 'board' }});
window.__rc = kern;
window.__plan = () => kern.getPlan();
window.__dbg = () => kern.getDebug();
</script>
</body>
</html>
"""
    DEMO.write_text(html, encoding="utf-8")
    print(f"{DEMO}\n  {DEMO.stat().st_size/1024:.0f} KB")


if __name__ == "__main__":
    main()
