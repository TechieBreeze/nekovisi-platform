import type { VNode } from 'vue'

/**
 * DataTable 列定义（04 组件体系 §4.1 冻结规范）
 * - 数字/ID/账号列：mono + 左对齐 + whitespace-nowrap（通过 className 传入）
 * - 布尔/勾选列居中（align: 'center'）
 */
export interface DataColumn<T> {
  key: string
  header: string
  /** 单元格自定义渲染；缺省回退到 row[key]（null/undefined/'' 显示 —） */
  cell?: (row: T) => VNode | string | number | null | undefined
  /** 排序取值；缺省取 row[key] */
  accessor?: (row: T) => string | number | boolean | null | undefined
  sortable?: boolean
  /** 列对齐（默认 left）：整张表统一对齐风格，操作/时间/状态列通过 meta.className 单独覆盖单元格内容 */
  align?: 'left' | 'center' | 'right'
  /** 追加到 th/td 的类（如 font-mono、whitespace-nowrap） */
  className?: string
  /** th 宽度（如 '120px'） */
  width?: string
}
