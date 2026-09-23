<script setup lang="ts">
// 结果输出渲染器（05 §2）：按 output.type 分派 text/table/download/chart
import type { OutputData } from '@/types/tool'

import ChartOutput from './ChartOutput.vue'
import DownloadOutput from './DownloadOutput.vue'
import TableOutput from './TableOutput.vue'
import TextOutput from './TextOutput.vue'

defineProps<{
  outputs: OutputData[]
}>()
</script>

<template>
  <div class="space-y-4">
    <template v-for="(output, index) in outputs" :key="index">
      <TextOutput v-if="output.type === 'text'" :content="output.content" />
      <TableOutput v-else-if="output.type === 'table'" :columns="output.columns" :rows="output.rows" />
      <DownloadOutput v-else-if="output.type === 'download'" :filename="output.filename" :path="output.path" />
      <ChartOutput
        v-else-if="output.type === 'chart'"
        :chart-type="output.chart_type"
        :data="output.data"
        :x-key="output.x_key"
        :y-key="output.y_key"
      />
      <div v-else class="rounded-lg border bg-card p-4 text-sm text-muted-foreground">
        未知输出类型：{{ (output as { type: string }).type }}
      </div>
    </template>
  </div>
</template>
