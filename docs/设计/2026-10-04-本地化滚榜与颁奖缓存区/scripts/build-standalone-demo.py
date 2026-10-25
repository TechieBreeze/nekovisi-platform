"""Bundle the production kernel and repository demo into an offline HTML file.

Requires frontend npm dependencies and Node. Paths are repository-relative;
no external contest-data file is needed. Works on Windows and Unix.
"""
import pathlib
import shutil
import subprocess

REPO = pathlib.Path(__file__).resolve().parents[4]
FE = REPO / "project/frontend-vue"
ROLL = FE / "src/components/rollcall"
DEMO = pathlib.Path(__file__).resolve().parents[1] / "rollcall-standalone-demo.html"


def bundle(entry: str, name: str) -> str:
    node = shutil.which("node")
    if not node:
        raise SystemExit("Node is required; install frontend dependencies with npm ci first")
    script = """
const esbuild = require('esbuild');
const result = esbuild.buildSync({entryPoints:[process.argv[1]], bundle:true,
  format:'iife', globalName:process.argv[2], target:'es2020', write:false});
process.stdout.write(result.outputFiles[0].text);
"""
    result = subprocess.run([node, "-e", script, entry, name], cwd=FE,
                            capture_output=True, text=True, encoding="utf-8", check=True)
    return result.stdout.replace("</script", "<\\/script")


def main():
    kernel = bundle("src/components/rollcall/resolverKernel.ts", "ResolverKernel")
    data = bundle("src/data/demoRollcallData.ts", "DemoData")
    css = (ROLL / "resolver.css").read_text(encoding="utf-8")
    html = f"""<!DOCTYPE html>
<html lang="zh-CN"><head><meta charset="utf-8">
<title>Nekovisi 滚榜单文件演示</title>
<style>{css}
html,body{{margin:0;height:100%;background:#000;overflow:hidden}}
</style></head><body>
<div id="resolverDemo" class="resolver-root"></div>
<script>{data}</script>
<script>{kernel}</script>
<script>
const kern = ResolverKernel.mountResolver(
  document.getElementById('resolverDemo'), DemoData.DEMO_ROLLCALL_DATA,
  {{showHud:true, initialView:'board'}});
window.__rc = kern;
window.__plan = () => kern.getPlan();
window.__dbg = () => kern.getDebug();
</script></body></html>
"""
    DEMO.write_text(html, encoding="utf-8")
    print(f"{DEMO}\n{DEMO.stat().st_size // 1024} KB")


if __name__ == "__main__":
    main()