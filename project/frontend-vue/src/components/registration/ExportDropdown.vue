<script setup lang="ts">
// 导出集中入口（05 §3.2）：导出当前记录 / 按来源导出 / 导出模板示例 CSV
import { onBeforeUnmount, ref } from 'vue'

import { ChevronDown, Download, FileDown, FolderDown, Table2 } from 'lucide-vue-next'
import { toast } from 'vue-sonner'

import { downloadExport } from '@/api/registration'
import { buildSampleCsv } from '@/lib/import-parser'
import { Button } from '@/components/ui/button'
import type { FieldDef } from '@/types/templates'

const props = defineProps<{
  formId: number
  formName: string
  fields: FieldDef[]
  sources: string[]
}>()

const open = ref(false)
const sourceMenu = ref(false)
const exporting = ref(false)
const menuRef = ref<HTMLElement | null>(null)

function close() {
  open.value = false
  sourceMenu.value = false
}

function onDocClick(e: MouseEvent) {
  if (menuRef.value && !menuRef.value.contains(e.target as Node)) close()
}

onBeforeUnmount(() => document.removeEventListener('mousedown', onDocClick))

function toggle() {
  open.value = !open.value
  if (!open.value) sourceMenu.value = false
  if (open.value) document.addEventListener('mousedown', onDocClick)
  else document.removeEventListener('mousedown', onDocClick)
}

function onKeydown(e: KeyboardEvent) {
  if (e.key === 'Escape') close()
}

async function exportAll() {
  exporting.value = true
  try {
    await downloadExport(props.formId, props.formName)
    toast.success('导出完成')
  } catch {
    toast.error('导出失败，请重试')
  } finally {
    exporting.value = false
    close()
  }
}

async function exportSource(source: string) {
  exporting.value = true
  try {
    await downloadExport(props.formId, props.formName, source)
    toast.success(`已导出「${source}」`)
  } catch {
    toast.error(`导出「${source}」失败`)
  } finally {
    exporting.value = false
    close()
  }
}

function exportSampleCsv() {
  const csv = buildSampleCsv(props.fields)
  const blob = new Blob([`\uFEFF${csv}`], { type: 'text/csv;charset=utf-8' })
  const url = URL.createObjectURL(blob)
  const a = document.createElement('a')
  a.href = url
  a.download = `${props.formName}-模板示例.csv`
  a.click()
  URL.revokeObjectURL(url)
  toast.success('模板示例已导出')
  close()
}
</script>

<template>
  <div ref="menuRef" class="relative">
    <Button
      variant="outline"
      size="sm"
      :disabled="exporting"
      aria-haspopup="menu"
      :aria-expanded="open"
      @click="toggle"
      @keydown="onKeydown"
    >
      <Download class="size-4" />
      导出
      <ChevronDown class="size-3.5 opacity-60" />
    </Button>

    <div
      v-if="open"
      class="absolute right-0 z-30 mt-1 w-48 rounded-md border bg-popover p-1 shadow-lg"
      role="menu"
    >
      <button
        type="button"
        role="menuitem"
        class="flex w-full items-center gap-2 rounded-sm px-2.5 py-1.5 text-left text-[13px] transition-colors hover:bg-accent"
        @click="exportAll"
      >
        <Table2 class="size-4 text-muted-foreground" />
        导出当前记录
      </button>

      <div class="relative">
        <button
          type="button"
          role="menuitem"
          class="flex w-full items-center gap-2 rounded-sm px-2.5 py-1.5 text-left text-[13px] transition-colors hover:bg-accent"
          @mouseenter="sourceMenu = true"
          @click="sourceMenu = !sourceMenu"
        >
          <FolderDown class="size-4 text-muted-foreground" />
          按来源导出
          <ChevronDown class="ml-auto size-3.5 opacity-60" />
        </button>
        <div
          v-if="sourceMenu"
          class="absolute left-full top-0 ml-1 max-h-56 w-44 overflow-y-auto rounded-md border bg-popover p-1 shadow-lg"
          role="menu"
        >
          <button
            v-for="s in sources"
            :key="s"
            type="button"
            role="menuitem"
            class="block w-full truncate rounded-sm px-2.5 py-1.5 text-left text-[13px] transition-colors hover:bg-accent"
            :title="s"
            @click="exportSource(s)"
          >
            {{ s }}
          </button>
          <p v-if="sources.length === 0" class="px-2.5 py-1.5 text-xs text-muted-foreground">暂无来源</p>
        </div>
      </div>

      <button
        type="button"
        role="menuitem"
        class="flex w-full items-center gap-2 rounded-sm px-2.5 py-1.5 text-left text-[13px] transition-colors hover:bg-accent"
        @click="exportSampleCsv"
      >
        <FileDown class="size-4 text-muted-foreground" />
        导出模板示例 CSV
      </button>
    </div>
  </div>
</template>
