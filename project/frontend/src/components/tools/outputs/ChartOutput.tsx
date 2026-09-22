import {
  BarChart,
  Bar,
  LineChart,
  Line,
  PieChart,
  Pie,
  XAxis,
  YAxis,
  Tooltip,
  ResponsiveContainer,
  Cell,
} from 'recharts'

interface ChartOutputProps {
  chart_type: string
  data: Record<string, unknown>[]
  x_key: string
  y_key: string
}

const COLORS = [
  'hsl(var(--chart-1, 220 70% 50%))',
  'hsl(var(--chart-2, 160 60% 45%))',
  'hsl(var(--chart-3, 30 80% 55%))',
  'hsl(var(--chart-4, 280 65% 60%))',
  'hsl(var(--chart-5, 340 75% 55%))',
]

export function ChartOutput({ chart_type, data, x_key, y_key }: ChartOutputProps) {
  return (
    <div className="rounded-lg border bg-card p-4">
      <ResponsiveContainer width="100%" height={300}>
        {renderChart(chart_type, data, x_key, y_key)}
      </ResponsiveContainer>
    </div>
  )
}

function renderChart(
  chart_type: string,
  data: Record<string, unknown>[],
  x_key: string,
  y_key: string
) {
  switch (chart_type) {
    case 'line':
      return (
        <LineChart data={data}>
          <XAxis dataKey={x_key} />
          <YAxis />
          <Tooltip />
          <Line type="monotone" dataKey={y_key} stroke="hsl(var(--primary))" />
        </LineChart>
      )
    case 'pie':
      return (
        <PieChart>
          <Tooltip />
          <Pie data={data} dataKey={y_key} nameKey={x_key} cx="50%" cy="50%" outerRadius={100}>
            {data.map((_, index) => (
              <Cell key={index} fill={COLORS[index % COLORS.length]} />
            ))}
          </Pie>
        </PieChart>
      )
    default:
      // bar chart as default fallback
      return (
        <BarChart data={data}>
          <XAxis dataKey={x_key} />
          <YAxis />
          <Tooltip />
          <Bar dataKey={y_key} fill="hsl(var(--primary))" />
        </BarChart>
      )
  }
}
