<script setup lang="ts">
// 资料管理 /files（05 §9 双栏）：
// 左 = 文件夹树（可折叠 + 新建入口）；右 = 文件列表（面包屑 + 上传/新建 + 行操作）
// 上传：多文件独立进度（XHR），失败可重试；删除走 ConfirmDialog danger。
import { computed, onMounted, ref } from 'vue'
import { ChevronRight, Download, Eye, FileSpreadsheet, FileText, Folder, FolderPlus, Image as ImageIcon, Paperclip, Pencil, Search, Trash2, Upload } from 'lucide-vue-next'
import { toast } from 'vue-sonner'

import { createFolder, deleteFile, fileDownloadUrl, getFileTree, renameFile, uploadFile } from '@/api/files'
import { ConfirmDialog, EmptyState, ErrorState, SkeletonList } from '@/components/common'
import FileTree from '@/components/files/FileTree.vue'
import CreateFolderDialog from '@/components/files/CreateFolderDialog.vue'
import PreviewDialog from '@/components/files/PreviewDialog.vue'
import RenameDialog from '@/components/files/RenameDialog.vue'
import UploadTaskList from '@/components/files/UploadTaskList.vue'
import PageHeader from '@/components/layout/PageHeader.vue'
import { Button } from '@/components/ui/button'
import { Input } from '@/components/ui/input'
import { cn } from '@/lib/utils'
import type { FileNode, UploadTask } from '@/types/file'

// ─── 树数据 ────────────────────────────────────────────────────
const tree = ref<FileNode[]>([])
const loading = ref(true)
const error = ref('')

async function load() {
  loading.value = true
  error.value = ''
  try {
    tree.value = await getFileTree()
  } catch (err) {
    error.value = (err as Error).message
  } finally {
    loading.value = false
  }
}

onMounted(load)

// ─── 当前目录（'' = 根） ──────────────────────────────────────
const currentPath = ref('')

/** 查找树中指定 path 的节点（目录） */
function findNode(nodes: FileNode[], path: string): FileNode | null {
  for (const n of nodes) {
    if (n.path === path) return n
    if (n.children) {
      const found = findNode(n.children, path)
      if (found) return found
    }
  }
  return null
}

const currentDir = computed<FileNode | null>(() =>
  currentPath.value === '' ? null : findNode(tree.value, currentPath.value),
)

const currentChildren = computed<FileNode[]>(() => {
  if (currentPath.value === '') return tree.value
  return currentDir.value?.children ?? []
})

const searchQuery = ref('')

const filteredChildren = computed<FileNode[]>(() => {
  const q = searchQuery.value.trim().toLowerCase()
  if (!q) return currentChildren.value
  return currentChildren.value.filter((n) => n.name.toLowerCase().includes(q))
})

const breadcrumbs = computed<Array<{ label: string; path: string }>>(() => {
  const parts = currentPath.value ? currentPath.value.split('/') : []
  const crumbs = [{ label: '全部文件', path: '' }]
  let acc = ''
  for (const part of parts) {
    acc = acc ? `${acc}/${part}` : part
    crumbs.push({ label: part, path: acc })
  }
  return crumbs
})

function selectDir(path: string) {
  currentPath.value = path
}

// ─── 上传 ──────────────────────────────────────────────────────
const tasks = ref<UploadTask[]>([])
const fileInput = ref<HTMLInputElement | null>(null)
const dragging = ref(false)

let taskSeq = 0
function addUploadFiles(files: File[]) {
  const dir = currentPath.value
  for (const file of files) {
    const id = `task-${++taskSeq}-${Date.now()}`
    const task: UploadTask = { id, name: file.name, dir, file, status: 'uploading', progress: 0 }
    tasks.value.push(task)
    runUpload(task)
  }
}

function runUpload(task: UploadTask) {
  task.status = 'uploading'
  task.progress = 0
  task.error = undefined
  uploadFile({
    file: task.file,
    dir: task.dir,
    onProgress: (p) => {
      task.progress = p
    },
  })
    .then(() => {
      task.status = 'completed'
      task.progress = 100
      toast.success(`「${task.name}」上传成功`)
      void load()
    })
    .catch((err: Error) => {
      task.status = 'failed'
      task.error = err.message
      toast.error(`「${task.name}」上传失败`)
    })
}

function onInputChange(e: Event) {
  const input = e.target as HTMLInputElement
  if (input.files && input.files.length > 0) addUploadFiles(Array.from(input.files))
  input.value = ''
}

function onDragLeave(e: DragEvent) {
  const target = e.currentTarget as HTMLElement | null
  if (target && e.relatedTarget && target.contains(e.relatedTarget as Node)) return
  dragging.value = false
}

function onDrop(e: DragEvent) {
  dragging.value = false
  const files = e.dataTransfer?.files
  if (files && files.length > 0) addUploadFiles(Array.from(files))
}

function retryTask(task: UploadTask) {
  runUpload(task)
}

function removeTask(id: string) {
  tasks.value = tasks.value.filter((t) => t.id !== id)
}

// ─── 新建文件夹 / 重命名 / 删除 ────────────────────────────────
const createOpen = ref(false)
const creating = ref(false)

async function handleCreateFolder(name: string) {
  creating.value = true
  try {
    await createFolder({ path: currentPath.value, name })
    toast.success(`文件夹「${name}」创建成功`)
    await load()
  } catch (err) {
    toast.error(`创建失败：${(err as Error).message}`)
  } finally {
    creating.value = false
  }
}

const renameTarget = ref<FileNode | null>(null)
const renameOpen = ref(false)
const renaming = ref(false)

function openRename(node: FileNode) {
  renameTarget.value = node
  renameOpen.value = true
}

async function handleRename(newName: string) {
  if (!renameTarget.value) return
  renaming.value = true
  try {
    await renameFile({ path: renameTarget.value.path, new_name: newName })
    toast.success('重命名成功')
    renameTarget.value = null
    await load()
  } catch (err) {
    toast.error(`重命名失败：${(err as Error).message}`)
  } finally {
    renaming.value = false
  }
}

const deleteTarget = ref<FileNode | null>(null)
const deleteOpen = ref(false)
const deleting = ref(false)

function openDelete(node: FileNode) {
  deleteTarget.value = node
  deleteOpen.value = true
}

async function handleDelete() {
  if (!deleteTarget.value) return
  deleting.value = true
  try {
    await deleteFile(deleteTarget.value.path)
    toast.success(`已删除「${deleteTarget.value.name}」`)
    // 若删除的是当前所在目录，回到父级
    if (currentPath.value === deleteTarget.value.path) {
      const parent = deleteTarget.value.path.split('/').slice(0, -1).join('/')
      currentPath.value = parent
    }
    deleteTarget.value = null
    await load()
  } catch (err) {
    toast.error(`删除失败：${(err as Error).message}`)
  } finally {
    deleting.value = false
  }
}

// ─── 预览 ──────────────────────────────────────────────────────
const previewTarget = ref<FileNode | null>(null)
const previewOpen = ref(false)

function openPreview(node: FileNode) {
  previewTarget.value = node
  previewOpen.value = true
}

// ─── 文件行操作 ────────────────────────────────────────────────
function isImageExt(node: FileNode): boolean {
  const ext = node.name.split('.').pop()?.toLowerCase() ?? ''
  return ['png', 'jpg', 'jpeg', 'gif', 'webp', 'svg'].includes(ext)
}

function isSpreadsheetExt(node: FileNode): boolean {
  const ext = node.name.split('.').pop()?.toLowerCase() ?? ''
  return ['xlsx', 'xls', 'csv'].includes(ext)
}

function isDocExt(node: FileNode): boolean {
  const ext = node.name.split('.').pop()?.toLowerCase() ?? ''
  return ['pdf', 'doc', 'docx', 'txt', 'md', 'markdown'].includes(ext)
}

function formatUpdatedAt(iso?: string | null): string {
  if (!iso) return ''
  return iso.slice(0, 16).replace('T', ' ')
}

function formatSize(bytes: number | null): string {
  if (bytes === null || bytes === undefined) return ''
  if (bytes < 1024) return `${bytes} B`
  if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1)} KB`
  return `${(bytes / (1024 * 1024)).toFixed(1)} MB`
}
</script>

<template>
  <div class="space-y-6">
    <PageHeader title="资料管理" desc="上传题目、公告、材料等文件，按文件夹组织，可在线预览常见格式">
      <template #actions>
        <Button variant="outline" @click="createOpen = true">
          <FolderPlus class="size-4" />
          新建文件夹
        </Button>
        <Button @click="fileInput?.click()">
          <Upload class="size-4" />
          上传文件
        </Button>
        <input ref="fileInput" type="file" multiple class="hidden" @change="onInputChange" />
      </template>
    </PageHeader>

    <!-- 多文件上传任务（独立进度） -->
    <UploadTaskList :tasks="tasks" @retry="retryTask" @remove="removeTask" />

    <div v-if="loading">
      <SkeletonList :count="4" />
    </div>

    <div v-else-if="error">
      <ErrorState :message="error" @retry="load" />
    </div>

    <div v-else class="grid gap-6 lg:grid-cols-[240px_minmax(0,1fr)]">
      <!-- 左栏：文件夹树 -->
      <aside class="min-h-[320px] rounded-lg border bg-card p-2 lg:min-h-[480px]">
        <div class="flex items-center justify-between px-2 pb-1 pt-1.5">
          <span class="text-xs font-medium text-muted-foreground">文件夹</span>
          <Button
            variant="ghost"
            size="icon"
            class="size-6 text-muted-foreground"
            aria-label="新建文件夹"
            @click="createOpen = true"
          >
            <FolderPlus class="size-3.5" />
          </Button>
        </div>
        <FileTree :nodes="tree" :current-path="currentPath" @select="selectDir" />
      </aside>

      <!-- 右栏：文件列表（整栏可拖拽上传） -->
      <section
        class="min-h-[320px] overflow-hidden rounded-lg border bg-card transition-colors lg:min-h-[480px]"
        :class="dragging ? 'border-dashed border-primary bg-primary-muted/40' : ''"
        @dragenter.prevent="dragging = true"
        @dragover.prevent
        @dragleave.prevent="onDragLeave"
        @drop.prevent="onDrop"
      >
        <!-- 面包屑 + 搜索 + 操作 -->
        <div class="flex flex-wrap items-center gap-2 border-b px-4 py-2.5">
          <nav class="flex min-w-0 flex-1 items-center gap-1 text-[13px]" aria-label="面包屑">
            <template v-for="(crumb, i) in breadcrumbs" :key="crumb.path">
              <ChevronRight v-if="i > 0" class="size-3 shrink-0 text-muted-foreground/50" />
              <button
                type="button"
                class="truncate rounded px-1.5 py-0.5 transition-colors"
                :aria-current="i === breadcrumbs.length - 1 ? 'location' : undefined"
                :class="
                  i === breadcrumbs.length - 1
                    ? 'font-medium text-foreground'
                    : 'text-muted-foreground hover:bg-accent hover:text-foreground'
                "
                @click="selectDir(crumb.path)"
              >
                {{ crumb.label }}
              </button>
            </template>
            <span v-if="currentChildren.length > 0" class="ml-1 shrink-0 text-xs text-muted-foreground">
              ({{ filteredChildren.length }} 项)
            </span>
          </nav>
          <div class="relative w-44">
            <Search class="pointer-events-none absolute left-2.5 top-1/2 size-3.5 -translate-y-1/2 text-muted-foreground" />
            <Input
              v-model="searchQuery"
              placeholder="筛选当前目录..."
              class="h-8 pl-8 text-xs"
              aria-label="筛选当前目录文件"
            />
          </div>
          <Button variant="outline" size="sm" @click="createOpen = true">
            <FolderPlus class="size-3.5" />
            新建文件夹
          </Button>
        </div>

        <!-- 拖拽提示 -->
        <div v-if="dragging" class="flex h-40 items-center justify-center text-sm font-medium text-primary">
          释放文件以上传到「{{ currentPath || '全部文件' }}」
        </div>

        <!-- 空态 -->
        <EmptyState
          v-else-if="currentChildren.length === 0"
          title="此目录暂无文件"
          description="拖拽文件到此处，或点击「上传文件」上传第一个文件。"
          class="m-4"
        >
          <template #action>
            <Button size="sm" @click="fileInput?.click()">
              <Upload class="size-3.5" />
              上传文件
            </Button>
          </template>
        </EmptyState>

        <EmptyState
          v-else-if="filteredChildren.length === 0"
          title="未找到匹配文件"
          description="尝试更换筛选关键词或清空搜索框。"
          class="m-4"
        />

        <!-- 文件行列表 -->
        <div v-else class="divide-y">
          <div
            v-for="node in filteredChildren"
            :key="node.path"
            class="group flex items-center gap-3 px-4 py-2.5 transition-colors hover:bg-muted/40"
          >
            <!-- 图标 -->
            <span
              aria-hidden="true"
              class="flex size-8 shrink-0 items-center justify-center rounded-md"
              :class="
                node.is_dir
                  ? 'bg-warning-muted text-warning'
                  : isSpreadsheetExt(node)
                    ? 'bg-success-muted text-success'
                    : isImageExt(node)
                      ? 'bg-info-muted text-info'
                      : 'bg-muted text-muted-foreground'
              "
            >
              <Folder v-if="node.is_dir" class="size-4" />
              <FileSpreadsheet v-else-if="isSpreadsheetExt(node)" class="size-4" />
              <ImageIcon v-else-if="isImageExt(node)" class="size-4" />
              <FileText v-else-if="isDocExt(node)" class="size-4" />
              <Paperclip v-else class="size-4" />
            </span>

            <!-- 名称 -->
            <button
              type="button"
              class="min-w-0 flex-1 truncate text-left text-[13px] transition-colors hover:text-primary"
              @click="node.is_dir ? selectDir(node.path) : openPreview(node)"
            >
              {{ node.name }}
            </button>

            <!-- 修改时间 -->
            <span v-if="node.updated_at" class="hidden shrink-0 text-xs tabular-nums text-muted-foreground/75 sm:inline">
              {{ formatUpdatedAt(node.updated_at) }}
            </span>

            <!-- 大小 -->
            <span v-if="!node.is_dir" class="w-16 shrink-0 text-right text-xs tabular-nums text-muted-foreground">
              {{ formatSize(node.size) }}
            </span>

            <!-- 操作（移动端常驻可见，桌面端悬停或键盘聚焦显示） -->
            <div class="flex shrink-0 items-center gap-0.5 transition-opacity sm:opacity-0 sm:focus-within:opacity-100 sm:group-hover:opacity-100">
              <Button
                v-if="!node.is_dir"
                variant="ghost"
                size="icon"
                class="size-7 text-muted-foreground"
                :aria-label="`预览 ${node.name}`"
                @click="openPreview(node)"
              >
                <Eye class="size-3.5" />
              </Button>
              <a
                v-if="!node.is_dir"
                :href="fileDownloadUrl(node.path)"
                download
                class="inline-flex size-7 items-center justify-center rounded-md text-muted-foreground transition-colors hover:bg-accent hover:text-accent-foreground"
                :aria-label="`下载 ${node.name}`"
                title="下载"
              >
                <Download class="size-3.5" />
              </a>
              <Button
                variant="ghost"
                size="icon"
                class="size-7 text-muted-foreground"
                :aria-label="`重命名 ${node.name}`"
                @click="openRename(node)"
              >
                <Pencil class="size-3.5" />
              </Button>
              <Button
                variant="ghost"
                size="icon"
                class="size-7 text-muted-foreground hover:text-destructive"
                :aria-label="`删除 ${node.name}`"
                @click="openDelete(node)"
              >
                <Trash2 class="size-3.5" />
              </Button>
            </div>
          </div>
        </div>
      </section>
    </div>

    <!-- 对话框 -->
    <CreateFolderDialog v-model:open="createOpen" :parent-path="currentPath" :loading="creating" @confirm="handleCreateFolder" />
    <RenameDialog v-model:open="renameOpen" :current-name="renameTarget?.name ?? ''" :loading="renaming" @confirm="handleRename" />
    <PreviewDialog v-model:open="previewOpen" :file="previewTarget" />
    <ConfirmDialog
      v-model:open="deleteOpen"
      title="确认删除"
      :description="
        deleteTarget?.is_dir
          ? `确定要删除文件夹「${deleteTarget?.name}」及其所有内容吗？`
          : `确定要删除文件「${deleteTarget?.name}」吗？`
      "
      warning="此操作不可撤销。"
      danger-level="danger"
      confirm-text="删除"
      :loading="deleting"
      @confirm="handleDelete"
    />
  </div>
</template>
