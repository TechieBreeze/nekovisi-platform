import { icons } from 'lucide-react'
import type { LucideIcon } from 'lucide-react'

interface DynamicIconProps {
  name: string
  className?: string
}

export function DynamicIcon({ name, className }: DynamicIconProps) {
  // Convert kebab-case to PascalCase for icons map lookup
  const pascalName = name
    .split('-')
    .map(part => part.charAt(0).toUpperCase() + part.slice(1))
    .join('')
  const Icon = icons[pascalName as keyof typeof icons] as LucideIcon | undefined
  if (!Icon) {
    const Fallback = icons['Wrench']
    return <Fallback className={className} />
  }
  return <Icon className={className} />
}
