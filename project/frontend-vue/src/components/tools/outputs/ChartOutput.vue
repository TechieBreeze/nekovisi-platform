<script setup lang="ts">
// chart 输出：ECharts（line / pie / bar，05 §2 结果区 chart → ECharts）
// echarts 按需动态加载（拆出独立 chunk，仅 chart 输出时下载）；
// 颜色使用设计令牌 chart-1..5 / muted-foreground / border（暗色自动适配）。
import { onBeforeUnmount, onMounted, ref, watch } from 'vue'
import type * as echartsNs from 'echarts'

import { cn } from '@/lib/utils'

const props = defineProps<{
  chartType: string
  data: Record<string, unknown>[]
  xKey: string
  yKey: string
}>()

const el = ref<HTMLDivElement | null>(null)
let echarts: typeof echartsNs | null = null
let chart: echartsNs.ECharts | null = null

function buildOption(): echartsNs.EChartsOption {
  const colors = [
    'var(--color-chart-1)',
    'var(--color-chart-2)',
    'var(--color-chart-3)',
    'var(--color-chart-4)',
    'var(--color-chart-5)',
  ]
  const labelColor = 'var(--color-muted-foreground)'
  const splitColor = 'var(--color-border)'
  const data = props.data ?? []

  const base = {
    color: colors,
    textStyle: { color: labelColor },
    tooltip: { trigger: 'axis' as const },
  }

  if (props.chartType === 'pie') {
    return {
      ...base,
      tooltip: { trigger: 'item' as const },
      series: [
        {
          type: 'pie',
          radius: ['35%', '70%'],
          data: data.map((d) => ({ name: String(d[props.xKey] ?? ''), value: Number(d[props.yKey] ?? 0) })),
          label: { color: labelColor },
        },
      ],
    }
  }

  if (props.chartType === 'line') {
    return {
      ...base,
      xAxis: { type: 'category' as const, data: data.map((d) => String(d[props.xKey] ?? '')), axisLine: { lineStyle: { color: splitColor } } },
      yAxis: { type: 'value' as const, splitLine: { lineStyle: { color: splitColor } } },
      series: [{ type: 'line' as const, smooth: true, data: data.map((d) => Number(d[props.yKey] ?? 0)), areaStyle: { opacity: 0.12 } }],
    }
  }

  // bar（默认）
  return {
    ...base,
    xAxis: { type: 'category' as const, data: data.map((d) => String(d[props.xKey] ?? '')), axisLine: { lineStyle: { color: splitColor } } },
    yAxis: { type: 'value' as const, splitLine: { lineStyle: { color: splitColor } } },
    series: [{ type: 'bar' as const, data: data.map((d) => Number(d[props.yKey] ?? 0)) }],
  }
}

async function render() {
  if (!el.value) return
  if (!echarts) {
    const mod = await import('echarts')
    echarts = (mod as typeof echartsNs) ?? (mod as unknown as { default: typeof echartsNs }).default
  }
  if (!chart) chart = echarts.init(el.value)
  chart.setOption(buildOption(), true)
}

function handleResize() {
  chart?.resize()
}

onMounted(() => {
  void render()
  window.addEventListener('resize', handleResize)
})

watch(() => [props.chartType, props.data, props.xKey, props.yKey] as const, render, { deep: true })

onBeforeUnmount(() => {
  window.removeEventListener('resize', handleResize)
  chart?.dispose()
  chart = null
})
</script>

<template>
  <div class="rounded-lg border bg-card p-4">
    <div ref="el" :class="cn('h-[300px] w-full', data.length === 0 && 'hidden')" />
    <p v-if="data.length === 0" class="py-12 text-center text-sm text-muted-foreground">无图表数据</p>
  </div>
</template>
