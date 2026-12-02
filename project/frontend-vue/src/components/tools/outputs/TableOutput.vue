<script setup lang="ts">
// table 输出：表格 + 导出 CSV / 复制（05 §2 结果区增强）
import { Copy, Download } from 'lucide-vue-next'
import { toast } from 'vue-sonner'

import { Button } from '@/components/ui/button'
import { EmptyState } from '@/components/common'

const props = defineProps<{
  columns: string[]
  rows: string[][]
}>()

function toCsv(): string {
  const esc = (v: string) => (/[",\n]/.test(v) ? `"${v.replace(/"/g, '""')}"` : v)
  const header = props.columns.map(esc).join(',')
  const body = props.rows.map((r) => r.map(esc).join(',')).join('\n')
  return `${header}\n${body}`
}

function downloadCsv() {
  const blob = new Blob(['\uFEFF' + toCsv()], { type: 'text/csv;charset=utf-8' })
  const url = URL.createObjectURL(blob)
  const a = document.createElement('a')
  a.href = url
  a.download = 'tool-result.csv'
  a.click()
  URL.revokeObjectURL(url)
}

async function copyCsv() {
  try {
    await navigator.clipboard.writeText(toCsv())
    toast.success('已复制 CSV')
  } catch {
    toast.error('复制失败，请手动选择复制')
  }
}
</script>

<template>
  <div class="overflow-hidden rounded-lg border bg-card">
    <div v-if="rows.length > 0" class="flex items-center justify-between gap-2 border-b px-3 py-2">
      <span class="text-xs text-muted-foreground">共 {{ rows.length }} 行</span>
      <div class="flex items-center gap-1">
        <Button variant="ghost" size="sm" class="h-7 gap-1 text-xs" @click="copyCsv">
          <Copy class="size-3" />
          复制 CSV
        </Button>
        <Button variant="outline" size="sm" class="h-7 gap-1 text-xs" @click="downloadCsv">
          <Download class="size-3" />
          导出 CSV
        </Button>
      </div>
    </div>
    <EmptyState v-if="rows.length === 0" title="无数据" />
    <div v-else class="max-h-[480px] overflow-auto">
      <table class="w-full border-collapse text-[13px]" data-testid="tool-table-output">
        <thead class="sticky top-0 bg-muted/80">
          <tr>
            <th scope="col" v-for="(col, i) in columns" :key="i" class="border-b px-3 py-2 text-left font-medium whitespace-nowrap">
              {{ col }}
            </th>
          </tr>
        </thead>
        <tbody>
          <tr v-for="(row, ri) in rows" :key="ri" class="odd:bg-muted/30">
            <td v-for="(cell, ci) in row" :key="ci" class="border-b px-3 py-1.5 whitespace-nowrap">
              {{ cell }}
            </td>
          </tr>
        </tbody>
      </table>
    </div>
  </div>
</template>
