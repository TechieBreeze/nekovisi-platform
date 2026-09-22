import { useState } from 'react'
import { Input } from '@/components/ui/input'

interface CountSelectorProps {
  value: number
  onChange: (count: number) => void
  max: number
}

export function CountSelector({ value, onChange, max }: CountSelectorProps) {
  const [customMode, setCustomMode] = useState(false)
  const presets = [1, 2, 3, 5]

  return (
    <div className="flex items-center gap-3" role="radiogroup" aria-label="抽取人数">
      <span className="text-sm text-slate-500">抽取人数</span>
      <div className="flex gap-2">
        {presets.map((n) => (
          <button
            key={n}
            role="radio"
            aria-checked={!customMode && value === n}
            onClick={() => {
              setCustomMode(false)
              onChange(n)
            }}
            className={`px-3 py-1.5 rounded-md text-sm font-medium transition-colors ${
              !customMode && value === n
                ? 'bg-blue-600 text-white'
                : 'bg-slate-100 text-slate-600 hover:bg-slate-200'
            }`}
            disabled={n > max}
          >
            {n}
          </button>
        ))}
        {customMode ? (
          <Input
            type="number"
            min={1}
            max={max}
            value={value}
            onChange={(e) => onChange(Math.min(Number(e.target.value) || 1, max))}
            className="w-16 h-8 text-sm"
            autoFocus
            onBlur={() => {
              if (presets.includes(value)) setCustomMode(false)
            }}
          />
        ) : (
          <button
            onClick={() => setCustomMode(true)}
            className="px-3 py-1.5 rounded-md text-sm font-medium transition-colors bg-slate-100 text-slate-600 hover:bg-slate-200"
          >
            自定义
          </button>
        )}
      </div>
    </div>
  )
}
