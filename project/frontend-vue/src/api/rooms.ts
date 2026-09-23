import { request } from './http'

import type { Room, SeatBatchCreate } from '@/types/rooms'

/** GET /api/rooms/ */
export function listRooms(): Promise<Room[]> {
  return request<Room[]>('/api/rooms/')
}

/** POST /api/rooms/ */
export function createRoom(data: { name: string }): Promise<Room> {
  return request<Room>('/api/rooms/', { method: 'POST', body: JSON.stringify(data) })
}

/** PUT /api/rooms/{id} */
export function updateRoom(id: number, data: { name: string }): Promise<Room> {
  return request<Room>(`/api/rooms/${id}`, { method: 'PUT', body: JSON.stringify(data) })
}

/** DELETE /api/rooms/{id} */
export function deleteRoom(id: number): Promise<void> {
  return request<void>(`/api/rooms/${id}`, { method: 'DELETE' })
}

/** POST /api/rooms/{roomId}/seats（追加） */
export function addSeats(roomId: number, data: SeatBatchCreate): Promise<unknown> {
  return request(`/api/rooms/${roomId}/seats`, { method: 'POST', body: JSON.stringify(data) })
}

/** PUT /api/rooms/{roomId}/seats（全量替换） */
export function replaceSeats(roomId: number, data: SeatBatchCreate): Promise<unknown> {
  return request(`/api/rooms/${roomId}/seats`, { method: 'PUT', body: JSON.stringify(data) })
}

/** DELETE /api/rooms/{roomId}/seats（清空） */
export function clearSeats(roomId: number): Promise<void> {
  return request<void>(`/api/rooms/${roomId}/seats`, { method: 'DELETE' })
}
