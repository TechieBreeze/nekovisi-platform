// 机房与座位（契约对齐 project/frontend/src/types/contest.ts + 后端 RoomsController）

export interface Seat {
  id: number
  room_id: number
  label: string
  sort_order: number
}

export interface Room {
  id: number
  name: string
  seat_count: number
  seats: Seat[]
  created_at: string
  updated_at: string
}

export interface SeatBatchCreate {
  mode: 'rule' | 'manual'
  prefix?: string
  start?: number
  end?: number
  labels?: string[]
}
