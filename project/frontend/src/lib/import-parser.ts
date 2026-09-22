import * as XLSX from 'xlsx'
import type { FieldDef } from '@/types/registration'

export interface ParseResult {
  headers: string[]
  rows: Record<string, unknown>[]
  totalRows: number
}

export interface ColumnMatch {
  field: FieldDef
  matchedHeader: string | null
}

/**
 * 解析 Excel/CSV 文件，返回表头和全部行数据
 */
export async function parseFile(file: File): Promise<ParseResult> {
  const buffer = await file.arrayBuffer()
  const workbook = XLSX.read(buffer, { cellDates: true })
  const sheetName = workbook.SheetNames[0]
  const sheet = workbook.Sheets[sheetName]

  // 获取表头
  const jsonData = XLSX.utils.sheet_to_json<Record<string, unknown>>(sheet, {
    defval: '',
  })

  if (jsonData.length === 0) {
    return { headers: [], rows: [], totalRows: 0 }
  }

  const headers = Object.keys(jsonData[0])

  return {
    headers,
    rows: jsonData,
    totalRows: jsonData.length,
  }
}

/**
 * 按列名（label）精确匹配字段，trim 后比较
 */
export function matchColumns(headers: string[], fields: FieldDef[]): ColumnMatch[] {
  const trimmedHeaders = headers.map((h) => h.trim())

  return fields.map((field) => {
    const matchIndex = trimmedHeaders.findIndex(
      (h) => h === field.label.trim()
    )
    return {
      field,
      matchedHeader: matchIndex >= 0 ? headers[matchIndex] : null,
    }
  })
}

/**
 * 根据匹配关系将 Excel 行数据转换为 {field.key: value} 格式
 * 做基础类型转换（number 字段 parseFloat，date 字段 toISOString）
 */
export function buildImportData(
  rows: Record<string, unknown>[],
  matches: ColumnMatch[]
): Record<string, unknown>[] {
  const activeMatches = matches.filter((m) => m.matchedHeader !== null)

  return rows.map((row) => {
    const record: Record<string, unknown> = {}

    for (const match of activeMatches) {
      const rawValue = row[match.matchedHeader!]
      record[match.field.key] = convertValue(rawValue, match.field.type)
    }

    return record
  })
}

function convertValue(value: unknown, type: string): unknown {
  if (value === null || value === undefined || value === '') {
    return null
  }

  switch (type) {
    case 'number': {
      const num = Number(value)
      return isNaN(num) ? value : num
    }
    case 'date': {
      if (value instanceof Date) {
        return value.toISOString().split('T')[0]
      }
      return String(value)
    }
    case 'multiselect': {
      // 多选字段可能以逗号分隔
      if (typeof value === 'string') {
        return value.split(',').map((s) => s.trim()).filter(Boolean)
      }
      return value
    }
    default:
      return String(value)
  }
}
