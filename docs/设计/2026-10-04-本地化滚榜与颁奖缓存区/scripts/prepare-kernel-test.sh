#!/usr/bin/env bash
# 为 verify-step-semantics.mjs 准备输入。
#
# 那个脚本在 Node（jsdom）里直接 mount 生产内核跑滚榜计划 —— 不经过浏览器，
# 迭代周期 1~2 秒，改一次 plan 就能立刻看到结果，不用 build + docker cp。
#
# 产物（resolverKernel.cjs / resolverBody.html / slot1.json）都是生成的，
# 已在 .gitignore / 本地忽略，不进版本库。
set -euo pipefail


HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO="$(cd "$HERE/../../../.." && pwd)"   # scripts → 滚榜目录 → 设计 → docs → 仓库根
FRONTEND="$REPO/project/frontend-vue"
[ -d "$FRONTEND" ] || { echo "找不到前端目录: $FRONTEND" >&2; exit 2; }
CONTAINER="${CONTAINER:-nekovisi-backend}"
SLOT="${SLOT:-1}"

echo "→ 编译内核"
# ★ 先删旧产物：编译失败时 set -e 会中止脚本，但旧 bundle 会留在原地，
#   下一次跑 verify-*.mjs 就继续测**旧代码** —— 症状是「改了半天数字没变」，
#   实测踩了三次（esbuild 把 20000 写成 2e4 那次、断括号那次）。
#   删掉之后失败就是真失败，不会拿旧产物冒充新代码。
rm -f "$HERE/resolverKernel.cjs"
(cd "$FRONTEND" && npx esbuild src/components/rollcall/resolverKernel.ts \
  --bundle --format=cjs --outfile="$HERE/resolverKernel.cjs" --loader:.ts=ts)
[ -s "$HERE/resolverKernel.cjs" ] || { echo "编译没产出 bundle" >&2; exit 1; }

echo "→ 导出 body 骨架"
python3 - "$FRONTEND/src/components/rollcall/resolverBody.ts" "$HERE/resolverBody.html" <<'PY'
import re, sys
src = open(sys.argv[1], encoding='utf-8').read()
m = re.search(r'RESOLVER_BODY_HTML\s*=\s*`(.+?)`', src, re.S)
if not m:
    sys.exit('没找到 RESOLVER_BODY_HTML')
open(sys.argv[2], 'w', encoding='utf-8').write(m.group(1))
print(f'  {len(m.group(1))} 字符')
PY

echo "→ 导出槽位 $SLOT 的数据"
sudo docker exec "$CONTAINER" sh -c \
  "cat /app/data/rollcall-slots/slot-$SLOT/data.json" > "$HERE/slot1.json"

echo "✓ 就绪，现在可以跑：node verify-step-semantics.mjs"
