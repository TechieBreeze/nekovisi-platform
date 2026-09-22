import { OjPreviewTab } from '@/components/accounts/OjPreviewTab'

export function Accounts() {
  return (
    <div className="h-full flex flex-col gap-4">
      <div className="shrink-0">
        <h2 className="text-2xl font-bold">OJ 概览</h2>
        <p className="text-sm text-muted-foreground mt-1">
          查看 DOMjudge 上的用户、团队、分组和机构数据
        </p>
      </div>

      <div className="flex-1 min-h-0">
        <OjPreviewTab />
      </div>
    </div>
  )
}
