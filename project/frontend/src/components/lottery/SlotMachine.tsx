import { useEffect, useRef, useState } from 'react'
import { Dice5 } from 'lucide-react'
import confetti from 'canvas-confetti'
import type { LotteryStatus } from '@/hooks/useLottery'

const ITEM_HEIGHT = 72
const VISIBLE_ITEMS = 5
const VIEWPORT_HEIGHT = ITEM_HEIGHT * VISIBLE_ITEMS

interface SlotColumnProps {
  names: string[]
  winner: string
  status: LotteryStatus
  delay: number
  onStop: () => void
}

function shuffle<T>(arr: T[]): T[] {
  const a = [...arr]
  for (let i = a.length - 1; i > 0; i--) {
    const j = Math.floor(Math.random() * (i + 1))
    ;[a[i], a[j]] = [a[j], a[i]]
  }
  return a
}

function SlotColumn({ names, winner, status, delay, onStop }: SlotColumnProps) {
  const rafRef = useRef<number>(0)
  const startTimeRef = useRef(0)
  const [displayList, setDisplayList] = useState<string[]>([])
  const [offset, setOffset] = useState(0)
  const [stopped, setStopped] = useState(true)
  const [winnerIdx, setWinnerIdx] = useState(-1)

  const totalDuration = 3500 + delay

  useEffect(() => {
    if (status === 'rolling') {
      setStopped(false)
      setWinnerIdx(-1)

      const others = shuffle(names.filter(n => n !== winner))
      const strip: string[] = []
      // ~50 items of scrolling content
      for (let i = 0; i < 50; i++) {
        strip.push(others[i % others.length] || names[i % names.length])
      }
      // Winner at known position
      const wIdx = strip.length
      strip.push(winner)
      // Trailing items
      for (let i = 0; i < 4; i++) {
        strip.push(others[(i + 7) % others.length] || names[i % names.length])
      }
      setDisplayList(strip)
      setWinnerIdx(wIdx)

      // Target: center winner in viewport
      const targetOffset = wIdx * ITEM_HEIGHT - (VIEWPORT_HEIGHT - ITEM_HEIGHT) / 2

      startTimeRef.current = performance.now() + delay

      const animate = (now: number) => {
        const elapsed = now - startTimeRef.current
        if (elapsed < 0) {
          rafRef.current = requestAnimationFrame(animate)
          return
        }

        const progress = Math.min(elapsed / totalDuration, 1)
        // Custom easing: fast acceleration then smooth deceleration
        const eased = progress < 0.3
          ? (progress / 0.3) * (progress / 0.3) * 0.3 // quadratic in
          : 0.3 + 0.7 * (1 - Math.pow(1 - (progress - 0.3) / 0.7, 4)) // quartic out

        setOffset(eased * targetOffset)

        if (progress >= 1) {
          setOffset(targetOffset)
          setStopped(true)
          onStop()
          return
        }
        rafRef.current = requestAnimationFrame(animate)
      }

      rafRef.current = requestAnimationFrame(animate)
    }
    return () => { if (rafRef.current) cancelAnimationFrame(rafRef.current) }
  // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [status])

  // Idle placeholder
  if (displayList.length === 0 && status !== 'rolling') {
    return (
      <div
        className="relative overflow-hidden rounded-2xl bg-gradient-to-b from-slate-100 to-slate-50 border border-slate-200 shadow-inner"
        style={{ height: VIEWPORT_HEIGHT }}
      >
        <div className="absolute inset-0 flex items-center justify-center">
          <span className="text-5xl font-black text-slate-200">?</span>
        </div>
        <div className="absolute inset-x-0 top-0 h-20 bg-gradient-to-b from-white to-transparent pointer-events-none" />
        <div className="absolute inset-x-0 bottom-0 h-20 bg-gradient-to-t from-white to-transparent pointer-events-none" />
        {/* Center indicator */}
        <div className="absolute inset-x-0 pointer-events-none" style={{ top: (VIEWPORT_HEIGHT - ITEM_HEIGHT) / 2, height: ITEM_HEIGHT }}>
          <div className="h-full mx-2 rounded-lg border-2 border-dashed border-slate-200" />
        </div>
      </div>
    )
  }

  return (
    <div
      className="relative overflow-hidden rounded-2xl bg-gradient-to-b from-slate-100 to-slate-50 border border-slate-200 shadow-inner"
      style={{ height: VIEWPORT_HEIGHT }}
    >
      <div className="absolute w-full" style={{ transform: `translateY(${-offset}px)` }}>
        {displayList.map((name, i) => (
          <div
            key={`${i}`}
            className="flex items-center justify-center whitespace-nowrap overflow-hidden px-4"
            style={{ height: ITEM_HEIGHT }}
          >
            <span className={`font-bold transition-all duration-500 ${
              stopped && i === winnerIdx
                ? 'text-blue-600 text-4xl scale-110'
                : 'text-slate-600 text-2xl'
            }`}>
              {name}
            </span>
          </div>
        ))}
      </div>

      {/* Center highlight */}
      <div className="absolute inset-x-0 pointer-events-none" style={{ top: (VIEWPORT_HEIGHT - ITEM_HEIGHT) / 2, height: ITEM_HEIGHT }}>
        <div className={`h-full mx-2 rounded-lg border-2 transition-colors duration-300 ${
          stopped && winnerIdx >= 0
            ? 'border-blue-400 bg-blue-50/40 shadow-lg shadow-blue-200/50'
            : 'border-blue-300/50 bg-blue-50/20'
        }`} />
      </div>

      {/* Fade masks */}
      <div className="absolute inset-x-0 top-0 h-24 bg-gradient-to-b from-white via-white/80 to-transparent pointer-events-none" />
      <div className="absolute inset-x-0 bottom-0 h-24 bg-gradient-to-t from-white via-white/80 to-transparent pointer-events-none" />
    </div>
  )
}

// --- Main Component ---

interface SlotMachineProps {
  names: string[]
  winners: string[]
  status: LotteryStatus
  onComplete: () => void
}

export function SlotMachine({ names, winners, status, onComplete }: SlotMachineProps) {
  const stoppedRef = useRef<Set<number>>(new Set())

  useEffect(() => {
    if (status === 'rolling') {
      stoppedRef.current = new Set()
    }
  }, [status])

  const handleColumnStop = (idx: number) => {
    stoppedRef.current.add(idx)
    if (stoppedRef.current.size === winners.length) {
      // Fire confetti!
      confetti({
        particleCount: 80 + winners.length * 20,
        spread: 70,
        origin: { y: 0.6 },
        colors: ['#3b82f6', '#60a5fa', '#93c5fd', '#fbbf24', '#f59e0b'],
      })
      setTimeout(onComplete, 300)
    }
  }

  // Responsive sizing
  const getColumnWidth = () => {
    const count = Math.max(winners.length, 1)
    if (count <= 1) return 'w-[380px]'
    if (count <= 2) return 'w-[320px]'
    if (count <= 3) return 'w-[270px]'
    if (count <= 5) return 'w-[220px]'
    return 'w-[180px]'
  }

  // No names
  if (names.length === 0) {
    return (
      <div className="flex flex-col items-center justify-center gap-4" style={{ height: VIEWPORT_HEIGHT }}>
        <Dice5 className="h-16 w-16 text-slate-200" />
        <p className="text-lg text-slate-400">在左侧面板加载名单后开始抽奖</p>
      </div>
    )
  }

  // Idle: single placeholder
  if (status === 'idle' && winners.length === 0) {
    return (
      <div className="flex gap-5 items-center justify-center">
        <div className={getColumnWidth()}>
          <SlotColumn names={names} winner="" status="idle" delay={0} onStop={() => {}} />
        </div>
      </div>
    )
  }

  return (
    <div className="flex gap-5 items-center justify-center flex-wrap">
      {winners.map((winner, idx) => (
        <div key={`col-${idx}`} className={getColumnWidth()}>
          <SlotColumn
            names={names}
            winner={winner}
            status={status}
            delay={idx * 500}
            onStop={() => handleColumnStop(idx)}
          />
        </div>
      ))}
    </div>
  )
}
