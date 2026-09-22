import type { ProblemResult } from '@/types/scoreboard'

interface ProblemCellProps {
  result?: ProblemResult
}

export function ProblemCell({ result }: ProblemCellProps) {
  if (!result) return <span className="text-muted-foreground/30">·</span>
  if (result.solved) {
    const cls = result.first_to_solve ? 'text-green-700 font-bold' : 'text-green-600'
    return (
      <span className={cls}>
        {result.first_to_solve && '★'}
        {result.time}
        {result.num_judged > 1 && <span className="text-[10px]">/{result.num_judged}</span>}
      </span>
    )
  }
  if (result.num_judged > 0) {
    return <span className="text-red-500">-{result.num_judged}</span>
  }
  if (result.num_pending > 0) {
    return <span className="text-blue-500">?</span>
  }
  return <span className="text-muted-foreground/30">·</span>
}
