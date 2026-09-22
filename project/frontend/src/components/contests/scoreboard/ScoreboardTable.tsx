import type { ScoreboardData } from '@/types/scoreboard'
import { ProblemCell } from './ProblemCell'

const MEDAL_LABELS: Record<string, string> = {
  gold: '🥇 金奖',
  silver: '🥈 银奖',
  bronze: '🥉 铜奖',
}

const MEDAL_COLORS: Record<string, string> = {
  gold: 'bg-yellow-50 border-yellow-300',
  silver: 'bg-gray-50 border-gray-300',
  bronze: 'bg-orange-50 border-orange-300',
}

interface ScoreboardTableProps {
  scoreboard: ScoreboardData
}

export function ScoreboardTable({ scoreboard }: ScoreboardTableProps) {
  return (
    <div className="border rounded-lg overflow-auto max-h-[600px]">
      <table className="w-full text-sm">
        <thead className="sticky top-0 bg-muted/80 backdrop-blur-sm">
          <tr className="border-b">
            <th className="px-3 py-2 text-left font-medium w-12">#</th>
            <th className="px-3 py-2 text-left font-medium">队伍</th>
            <th className="px-3 py-2 text-left font-medium">学校</th>
            <th className="px-3 py-2 text-center font-medium w-16">解题</th>
            <th className="px-3 py-2 text-center font-medium w-16">罚时</th>
            <th className="px-3 py-2 text-center font-medium w-16">奖项</th>
            {scoreboard.problems.map((p) => (
              <th key={p.id} className="px-2 py-2 text-center font-medium w-14" title={p.name}>
                {p.label}
              </th>
            ))}
          </tr>
        </thead>
        <tbody>
          {scoreboard.rows.map((row) => (
            <tr
              key={row.team_id}
              className={`border-b hover:bg-muted/30 ${row.medal ? MEDAL_COLORS[row.medal] : ''}`}
            >
              <td className="px-3 py-1.5 font-mono">{row.rank}</td>
              <td className="px-3 py-1.5 font-medium">{row.team_name}</td>
              <td className="px-3 py-1.5 text-muted-foreground">{row.organization}</td>
              <td className="px-3 py-1.5 text-center font-semibold">{row.num_solved}</td>
              <td className="px-3 py-1.5 text-center text-muted-foreground">{row.total_time}</td>
              <td className="px-3 py-1.5 text-center text-xs">
                {row.medal ? MEDAL_LABELS[row.medal] : ''}
              </td>
              {scoreboard.problems.map((p) => {
                const pr = row.problems.find((x) => x.problem_id === p.id)
                return (
                  <td key={p.id} className="px-2 py-1.5 text-center text-xs">
                    <ProblemCell result={pr} />
                  </td>
                )
              })}
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  )
}
