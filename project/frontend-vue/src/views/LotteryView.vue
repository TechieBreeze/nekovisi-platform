<script setup lang="ts">
// 抽奖 /lottery（05 §12 全屏）：左设置面板 + 右老虎机 + 底部控制
// 演示模式：隐藏设置面板（适合投影）；键盘：空格/Enter 开始、Esc 返回首页。
import { onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { ArrowLeft, Dices, Presentation } from 'lucide-vue-next'
import { useRouter } from 'vue-router'

import CountSelector from '@/components/lottery/CountSelector.vue'
import LotterySettingsPanel from '@/components/lottery/LotterySettingsPanel.vue'
import ResultPanel from '@/components/lottery/ResultPanel.vue'
import SlotMachine from '@/components/lottery/SlotMachine.vue'
import { useLottery } from '@/composables/useLottery'
import { Button } from '@/components/ui/button'
import { cn } from '@/lib/utils'

const router = useRouter()
const lottery = useLottery()
const demoMode = ref(false)
let resetTimer: ReturnType<typeof setTimeout> | null = null

// 动画完成后 1.5s 重置状态（沿用旧 React 语义）
watch(
  () => lottery.state.status,
  (status) => {
    if (resetTimer) clearTimeout(resetTimer)
    if (status === 'complete') {
      resetTimer = setTimeout(() => lottery.resetStatus(), 1500)
    }
  },
)

function handleKeydown(e: KeyboardEvent) {
  const tag = (e.target as HTMLElement)?.tagName
  if (tag === 'INPUT' || tag === 'TEXTAREA' || tag === 'SELECT') return
  if (e.key === ' ' || e.key === 'Enter') {
    e.preventDefault()
    if (lottery.canDraw.value && lottery.state.status !== 'rolling') {
      lottery.startDraw()
    }
  }
  if (e.key === 'Escape') {
    void router.push('/')
  }
}

onMounted(() => window.addEventListener('keydown', handleKeydown))
onBeforeUnmount(() => {
  window.removeEventListener('keydown', handleKeydown)
  if (resetTimer) clearTimeout(resetTimer)
})
</script>

<template>
  <div class="flex h-screen w-screen overflow-hidden bg-gradient-to-br from-background via-card to-primary-muted/40">
    <!-- 左栏：设置面板（演示模式收起） -->
    <aside
      class="flex w-80 shrink-0 flex-col border-r bg-card/80 backdrop-blur transition-all"
      :class="cn(demoMode && 'w-0 overflow-hidden border-r-0')"
    >
      <div class="flex h-14 shrink-0 items-center gap-3 border-b px-4">
        <Button variant="ghost" size="icon" class="size-8" aria-label="返回主页" @click="router.push('/')">
          <ArrowLeft class="size-4" />
        </Button>
        <Dices class="size-4 text-primary" />
        <span class="text-base font-semibold">抽奖</span>
      </div>

      <div class="flex-1 overflow-auto p-4">
        <LotterySettingsPanel
          :source="lottery.state.source"
          :contest-id="lottery.state.contestId"
          :allow-repeat="lottery.state.allowRepeat"
          @update:source="lottery.setSource"
          @update:contest-id="lottery.setContestId"
          @update:allow-repeat="lottery.setAllowRepeat"
          @update:names="lottery.setNames"
        />
      </div>

      <div class="shrink-0 border-t bg-muted/30 px-4 py-3 text-sm text-muted-foreground">
        <template v-if="lottery.state.names.length > 0">
          <div class="flex items-center justify-between">
            <span>
              可抽 <strong class="text-foreground">{{ lottery.availableNames.value.length }}</strong> 人
            </span>
            <span class="text-xs">共 {{ lottery.state.names.length }} 人</span>
          </div>
        </template>
        <span v-else>未加载名单</span>
      </div>
    </aside>

    <!-- 右：老虎机 + 底部控制 -->
    <div class="flex min-w-0 flex-1 flex-col">
      <!-- 顶栏：演示模式开关 -->
      <div class="flex h-14 shrink-0 items-center justify-end border-b bg-card/40 px-4">
        <Button variant="outline" size="sm" class="gap-1.5" @click="demoMode = !demoMode">
          <Presentation class="size-3.5" />
          {{ demoMode ? '退出演示模式' : '演示模式' }}
        </Button>
      </div>

      <!-- 老虎机 -->
      <div class="flex min-h-0 flex-1 items-center justify-center px-8">
        <div class="w-full max-w-5xl">
          <SlotMachine
            :names="lottery.availableNames.value"
            :winners="lottery.state.currentWinners"
            :status="lottery.state.status"
            @complete="lottery.completeDraw"
          />
        </div>
      </div>

      <!-- 底部控制 -->
      <div class="shrink-0 border-t bg-card/60 px-8 py-5 backdrop-blur">
        <div class="mx-auto flex max-w-5xl items-center justify-between">
          <CountSelector
            :value="lottery.state.drawCount"
            :max="Math.max(lottery.availableNames.value.length, 1)"
            @update:value="lottery.setDrawCount"
          />

          <Button
            size="lg"
            class="rounded-full px-12 py-4 text-lg font-semibold shadow-lg"
            :disabled="!lottery.canDraw.value || lottery.state.status === 'rolling'"
            aria-label="开始抽奖"
            @click="lottery.startDraw()"
          >
            {{ lottery.state.status === 'rolling' ? '抽取中...' : '开始抽奖' }}
          </Button>

          <div class="w-[180px] text-right">
            <p v-if="lottery.isExhausted.value" class="text-sm font-medium text-warning">全部抽完</p>
          </div>
        </div>

        <div v-if="lottery.state.results.length > 0" class="mx-auto mt-4 max-w-5xl border-t pt-4">
          <ResultPanel :results="lottery.state.results" @clear="lottery.clearResults" />
        </div>
      </div>
    </div>
  </div>
</template>
