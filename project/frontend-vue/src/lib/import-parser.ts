// Excel/CSV 解析与列映射（移植自 project/frontend/src/lib/import-parser.ts，依赖 xlsx）
import * as XLSX from 'xlsx'

import type { ColumnMatch, ParseResult } from '@/types/registration'
import type { FieldDef } from '@/types/templates'

/** 解析 Excel/CSV 文件，返回表头和全部行数据（CSV 自动兼容 UTF-8 / UTF-8 BOM / GB18030 中文编码） */
export async function parseFile(file: File): Promise<ParseResult> {
  const buffer = await file.arrayBuffer()
  let workbook: XLSX.WorkBook
  if (/\.csv$/i.test(file.name)) {
    let text: string
    try {
      text = new TextDecoder('utf-8', { fatal: true }).decode(buffer)
    } catch {
      try {
        text = new TextDecoder('gb18030').decode(buffer)
      } catch {
        text = new TextDecoder('utf-8').decode(buffer)
      }
    }
    if (text.charCodeAt(0) === 0xfeff) text = text.slice(1)
    workbook = XLSX.read(text, { type: 'string', cellDates: true })
  } else {
    workbook = XLSX.read(buffer, { type: 'array', cellDates: true })
  }
  const sheetName = workbook.SheetNames[0]
  const sheet = workbook.Sheets[sheetName]

  const jsonData = XLSX.utils.sheet_to_json<Record<string, unknown>>(sheet, { defval: '' })

  if (jsonData.length === 0) {
    return { headers: [], rows: [], totalRows: 0 }
  }

  const headers = Object.keys(jsonData[0])
  return { headers, rows: jsonData, totalRows: jsonData.length }
}

/** 按列名（label）精确匹配字段，trim 后比较 */
export function matchColumns(headers: string[], fields: FieldDef[]): ColumnMatch[] {
  const trimmedHeaders = headers.map((h) => h.trim())
  return fields.map((field) => {
    const matchIndex = trimmedHeaders.findIndex((h) => h === field.label.trim())
    return {
      field,
      matchedHeader: matchIndex >= 0 ? headers[matchIndex] : null,
    }
  })
}

/** 根据匹配关系将 Excel 行数据转换为 {field.key: value} 格式，并做基础类型转换 */
export function buildImportData(rows: Record<string, unknown>[], matches: ColumnMatch[]): Record<string, unknown>[] {
  const activeMatches = matches.filter((m) => m.matchedHeader !== null)
  return rows.map((row) => {
    const record: Record<string, unknown> = {}
    for (const match of activeMatches) {
      record[match.field.key] = convertValue(row[match.matchedHeader!], match.field.type)
    }
    return record
  })
}

function convertValue(value: unknown, type: string): unknown {
  if (value === null || value === undefined || value === '') return null
  switch (type) {
    case 'number': {
      const num = Number(value)
      return Number.isNaN(num) ? value : num
    }
    case 'date': {
      if (value instanceof Date) return value.toISOString().split('T')[0]
      return String(value)
    }
    case 'multiselect': {
      if (typeof value === 'string') {
        return value.split(',').map((s) => s.trim()).filter(Boolean)
      }
      return value
    }
    default:
      return String(value)
  }
}

/** 生成「导出模板示例 CSV」（表头 = 字段 label） */
export function buildSampleCsv(fields: FieldDef[]): string {
  const header = fields.map((f) => csvEscape(f.label)).join(',')
  return `${header}\n`
}

function csvEscape(value: string): string {
  if (/[",\n]/.test(value)) return `"${value.replace(/"/g, '""')}"`
  return value
}
