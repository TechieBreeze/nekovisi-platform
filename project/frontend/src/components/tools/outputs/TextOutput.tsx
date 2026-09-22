interface TextOutputProps {
  content: string
}

export function TextOutput({ content }: TextOutputProps) {
  return (
    <div className="rounded-lg border bg-card p-4">
      <div className="whitespace-pre-wrap text-sm font-mono">{content}</div>
    </div>
  )
}
