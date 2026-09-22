import type { OutputData } from '@/types/tool'
import { TextOutput } from './outputs/TextOutput'
import { TableOutput } from './outputs/TableOutput'
import { DownloadOutput } from './outputs/DownloadOutput'
import { ChartOutput } from './outputs/ChartOutput'

interface OutputRendererProps {
  outputs: OutputData[]
}

export function OutputRenderer({ outputs }: OutputRendererProps) {
  return (
    <div className="space-y-4">
      {outputs.map((output, index) => (
        <OutputItem key={index} output={output} />
      ))}
    </div>
  )
}

function OutputItem({ output }: { output: OutputData }) {
  switch (output.type) {
    case 'text':
      return <TextOutput content={output.content} />
    case 'table':
      return <TableOutput columns={output.columns} rows={output.rows} />
    case 'download':
      return <DownloadOutput filename={output.filename} path={output.path} />
    case 'chart':
      return (
        <ChartOutput
          chart_type={output.chart_type}
          data={output.data}
          x_key={output.x_key}
          y_key={output.y_key}
        />
      )
    default:
      return (
        <div className="rounded-lg border bg-card p-4">
          <p className="text-muted-foreground text-sm">
            未知输出类型: {(output as { type: string }).type}
          </p>
        </div>
      )
  }
}
