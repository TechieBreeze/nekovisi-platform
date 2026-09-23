// 极简 Markdown 渲染器（无第三方依赖，用于文件预览与工具 text 输出）
// 支持：标题 / 加粗 / 行内代码 / 代码块 / 列表（有序无序）/ 链接 / 分隔线 / 段落。
// 不执行 HTML（先转义），预览场景足够；完整渲染可后续换 marked/markdown-it。

function escapeHtml(text: string): string {
  return text
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;')
}

function inline(text: string): string {
  return escapeHtml(text)
    .replace(/\*\*([^*]+)\*\*/g, '<strong>$1</strong>')
    .replace(/`([^`]+)`/g, '<code class="rounded bg-muted px-1 py-0.5 font-mono text-[0.9em]">$1</code>')
    .replace(
      /\[([^\]]+)\]\((https?:\/\/[^)\s]+)\)/g,
      '<a class="text-primary underline underline-offset-2" href="$2" target="_blank" rel="noopener">$1</a>',
    )
}

/** 将 Markdown 文本渲染为 HTML 字符串（已转义，安全注入用 v-html） */
export function renderMarkdown(src: string): string {
  const lines = src.replace(/\r\n/g, '\n').split('\n')
  const out: string[] = []
  let i = 0

  const flushCode = (buf: string[]) => {
    if (buf.length === 0) return
    out.push(`<pre class="overflow-x-auto rounded-md bg-muted/60 p-3 font-mono text-[13px] leading-relaxed">${buf.join('\n')}</pre>`)
    buf.length = 0
  }

  const buf: string[] = []
  while (i < lines.length) {
    const line = lines[i]

    // 代码块
    if (line.trim().startsWith('```')) {
      flushCode(buf)
      const block: string[] = []
      i++
      while (i < lines.length && !lines[i].trim().startsWith('```')) {
        block.push(escapeHtml(lines[i]))
        i++
      }
      i++ // 跳过结束 ```
      out.push(`<pre class="overflow-x-auto rounded-md bg-muted/60 p-3 font-mono text-[13px] leading-relaxed">${block.join('\n')}</pre>`)
      continue
    }

    // 标题
    const heading = line.match(/^(#{1,4})\s+(.+)$/)
    if (heading) {
      flushCode(buf)
      const level = heading[1].length
      const cls = level <= 2 ? 'font-semibold' : 'font-medium text-muted-foreground'
      out.push(`<h${level} class="mb-1 mt-3 text-base ${cls}">${inline(heading[2])}</h${level}>`)
      i++
      continue
    }

    // 分隔线
    if (/^(\s*[-*_]\s*){3,}$/.test(line)) {
      flushCode(buf)
      out.push('<hr class="my-3 border-border" />')
      i++
      continue
    }

    // 列表项（简单处理，不嵌套）
    const ul = line.match(/^\s*[-*+]\s+(.+)$/)
    const ol = line.match(/^\s*\d+[.)]\s+(.+)$/)
    if (ul || ol) {
      flushCode(buf)
      const tag = ul ? 'ul' : 'ol'
      const items: string[] = [inline((ul ?? ol)![1])]
      i++
      while (i < lines.length) {
        const u2 = lines[i].match(/^\s*[-*+]\s+(.+)$/)
        const o2 = lines[i].match(/^\s*\d+[.)]\s+(.+)$/)
        if ((ul && u2) || (ol && o2)) {
          items.push(inline((u2 ?? o2)![1]))
          i++
        } else break
      }
      out.push(`<${tag} class="my-2 list-inside space-y-0.5 text-[13px] ${tag === 'ul' ? 'list-disc' : 'list-decimal'}">${items
        .map((it) => `<li>${it}</li>`)
        .join('')}</${tag}>`)
      continue
    }

    // 空行 → 段落分隔
    if (line.trim() === '') {
      flushCode(buf)
      out.push('')
      i++
      continue
    }

    buf.push(line)
    i++
  }
  flushCode(buf)

  const joined = out.join('\n')
  // 将连续非空文本行合并为段落（保留 <pre>/<h>/<ul>/<ol>/<hr> 结构）
  const final: string[] = []
  let para: string[] = []
  const pushPara = () => {
    if (para.length > 0) {
      final.push(`<p class="text-[13px] leading-relaxed">${para.map(inline).join('<br />')}</p>`)
      para = []
    }
  }
  for (const block of joined.split('\n')) {
    if (block === '') {
      pushPara()
    } else if (block.startsWith('<') && !block.startsWith('<p')) {
      pushPara()
      final.push(block)
    } else {
      para.push(block)
    }
  }
  pushPara()
  return final.join('\n')
}
