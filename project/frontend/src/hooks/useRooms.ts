import { useQuery, useMutation, useQueryClient } from '@tanstack/react-query'
import { fetchAPI } from '@/lib/api'
import type { Room, RoomCreate, RoomUpdate, SeatBatchCreate, Seat } from '@/types/contest'

// ─── Room Hooks ───────────────────────────────────────────────

export function useRooms() {
  return useQuery({
    queryKey: ['rooms'],
    queryFn: () => fetchAPI<Room[]>('/rooms/'),
  })
}

export function useCreateRoom() {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: (data: RoomCreate) =>
      fetchAPI<Room>('/rooms/', {
        method: 'POST',
        body: JSON.stringify(data),
      }),
    onSuccess: () => qc.invalidateQueries({ queryKey: ['rooms'] }),
  })
}

export function useUpdateRoom() {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: ({ id, data }: { id: number; data: RoomUpdate }) =>
      fetchAPI<Room>(`/rooms/${id}`, {
        method: 'PUT',
        body: JSON.stringify(data),
      }),
    onSuccess: () => qc.invalidateQueries({ queryKey: ['rooms'] }),
  })
}

export function useDeleteRoom() {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: (id: number) =>
      fetchAPI<void>(`/rooms/${id}`, { method: 'DELETE' }),
    onSuccess: () => qc.invalidateQueries({ queryKey: ['rooms'] }),
  })
}

export function useAddSeats() {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: ({ roomId, data }: { roomId: number; data: SeatBatchCreate }) =>
      fetchAPI<Seat[]>(`/rooms/${roomId}/seats`, {
        method: 'POST',
        body: JSON.stringify(data),
      }),
    onSuccess: () => qc.invalidateQueries({ queryKey: ['rooms'] }),
  })
}

export function useReplaceSeats() {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: ({ roomId, data }: { roomId: number; data: SeatBatchCreate }) =>
      fetchAPI<Seat[]>(`/rooms/${roomId}/seats`, {
        method: 'PUT',
        body: JSON.stringify(data),
      }),
    onSuccess: () => qc.invalidateQueries({ queryKey: ['rooms'] }),
  })
}

export function useClearSeats() {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: (roomId: number) =>
      fetchAPI<void>(`/rooms/${roomId}/seats`, { method: 'DELETE' }),
    onSuccess: () => qc.invalidateQueries({ queryKey: ['rooms'] }),
  })
}
