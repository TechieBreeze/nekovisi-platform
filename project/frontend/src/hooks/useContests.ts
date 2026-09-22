import { useQuery, useMutation, useQueryClient } from '@tanstack/react-query'
import { fetchAPI } from '@/lib/api'
import type {
  AssignSeatsResult,
  Contest,
  ContestAccount,
  ContestCreate,
  ContestListItem,
  ContestStatus,
  GenerateAccountsResult,
  GroupRoomMapping,
  PushTaskStatus,
  PushToOjResult,
  SeatAssignmentsResponse,
  VerifyPushResult,
} from '@/types/contest'

// ─── Contest Hooks ───────────────────────────────────────────────

export function useContests() {
  return useQuery({
    queryKey: ['contests'],
    queryFn: () => fetchAPI<ContestListItem[]>('/contests/'),
  })
}

export function useContest(id: number | undefined) {
  return useQuery({
    queryKey: ['contests', id],
    queryFn: () => fetchAPI<Contest>(`/contests/${id}`),
    enabled: !!id,
  })
}

export function useCreateContest() {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: (data: ContestCreate) =>
      fetchAPI<Contest>('/contests/', {
        method: 'POST',
        body: JSON.stringify(data),
      }),
    onSuccess: () => qc.invalidateQueries({ queryKey: ['contests'] }),
  })
}

export function useUpdateContest() {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: ({ id, data }: { id: number; data: Record<string, unknown> }) =>
      fetchAPI<Contest>(`/contests/${id}`, {
        method: 'PUT',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify(data),
      }),
    onSuccess: (_, variables) => {
      qc.invalidateQueries({ queryKey: ['contests'] })
      qc.invalidateQueries({ queryKey: ['contests', variables.id] })
    },
  })
}

export function useDeleteContest() {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: (id: number) =>
      fetchAPI<void>(`/contests/${id}`, { method: 'DELETE' }),
    onSuccess: () => qc.invalidateQueries({ queryKey: ['contests'] }),
  })
}

export function useUpdateContestStatus() {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: ({ id, status }: { id: number; status: ContestStatus }) =>
      fetchAPI<Contest>(`/contests/${id}/status`, {
        method: 'PUT',
        body: JSON.stringify({ status }),
      }),
    onSuccess: (_, variables) => {
      qc.invalidateQueries({ queryKey: ['contests'] })
      qc.invalidateQueries({ queryKey: ['contests', variables.id] })
    },
  })
}

export function useUpdateContestRooms() {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: ({ id, roomIds }: { id: number; roomIds: number[] }) =>
      fetchAPI<Contest>(`/contests/${id}/rooms`, {
        method: 'PUT',
        body: JSON.stringify(roomIds),
      }),
    onSuccess: (_, variables) => {
      qc.invalidateQueries({ queryKey: ['contests', variables.id] })
    },
  })
}

export function useUpdateGroupMappings() {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: ({
      id,
      mappings,
    }: {
      id: number
      mappings: GroupRoomMapping[]
    }) =>
      fetchAPI<Contest>(`/contests/${id}/group-mappings`, {
        method: 'PUT',
        body: JSON.stringify({ mappings }),
      }),
    onSuccess: (_, variables) => {
      qc.invalidateQueries({ queryKey: ['contests', variables.id] })
    },
  })
}

// ─── Seat Assignment Hooks ──────────────────────────────────────

export function useSeatAssignments(contestId: number | undefined) {
  return useQuery({
    queryKey: ['contests', contestId, 'seat-assignments'],
    queryFn: () =>
      fetchAPI<SeatAssignmentsResponse>(
        `/contests/${contestId}/seat-assignments`
      ),
    enabled: !!contestId,
  })
}

export function useAssignSeats() {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: ({ id, force, mode }: { id: number; force?: boolean; mode?: string }) => {
      const params = new URLSearchParams()
      if (force) params.set('force', 'true')
      if (mode) params.set('mode', mode)
      const qs = params.toString()
      return fetchAPI<AssignSeatsResult>(
        `/contests/${id}/assign-seats${qs ? `?${qs}` : ''}`,
        { method: 'POST' }
      )
    },
    onSuccess: (_, variables) => {
      qc.invalidateQueries({ queryKey: ['contests', variables.id] })
      qc.invalidateQueries({
        queryKey: ['contests', variables.id, 'seat-assignments'],
      })
    },
  })
}

export function useClearAssignments() {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: (id: number) =>
      fetchAPI<{ ok: boolean; deleted_count: number }>(
        `/contests/${id}/seat-assignments`,
        { method: 'DELETE' }
      ),
    onSuccess: (_, id) => {
      qc.invalidateQueries({ queryKey: ['contests', id] })
      qc.invalidateQueries({
        queryKey: ['contests', id, 'seat-assignments'],
      })
    },
  })
}

// ─── Account Hooks ──────────────────────────────────────────────

export function useContestAccounts(contestId: number | undefined, refetchInterval?: number | false) {
  return useQuery({
    queryKey: ['contests', contestId, 'accounts'],
    queryFn: () =>
      fetchAPI<ContestAccount[]>(`/contests/${contestId}/accounts`),
    enabled: !!contestId,
    refetchInterval,
  })
}

export function useGenerateAccounts() {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: ({ contestId, passwordLength }: { contestId: number; passwordLength?: number }) =>
      fetchAPI<GenerateAccountsResult>(
        `/contests/${contestId}/generate-accounts`,
        {
          method: 'POST',
          headers: { 'Content-Type': 'application/json' },
          body: JSON.stringify({ password_length: passwordLength }),
        }
      ),
    onSuccess: (_, { contestId }) => {
      qc.invalidateQueries({ queryKey: ['contests', contestId] })
      qc.invalidateQueries({ queryKey: ['contests', contestId, 'accounts'] })
    },
  })
}

export function usePushToOj() {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: ({ id, accountType, force }: { id: number; accountType: string; force?: boolean }) =>
      fetchAPI<PushToOjResult>(
        `/contests/${id}/push-to-oj?account_type=${accountType}${force ? '&force=true' : ''}`,
        { method: 'POST' }
      ),
    onSuccess: (_, { id }) => {
      qc.invalidateQueries({ queryKey: ['contests', id] })
      qc.invalidateQueries({ queryKey: ['contests', id, 'accounts'] })
    },
  })
}

export function usePushStatus(contestId: number | null, accountType: string) {
  return useQuery({
    queryKey: ['push-status', contestId, accountType],
    queryFn: () =>
      fetchAPI<PushTaskStatus>(
        `/contests/${contestId}/push-status?account_type=${accountType}`
      ),
    enabled: !!contestId,
    refetchInterval: (query) => {
      const status = query.state.data?.status
      return status === 'running' ? 2000 : false
    },
  })
}

export function useCleanupContest() {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: (id: number) =>
      fetchAPI<{ ok: boolean; message: string }>(
        `/contests/${id}/cleanup`,
        { method: 'POST' }
      ),
    onSuccess: (_, id) => {
      qc.invalidateQueries({ queryKey: ['contests', id] })
      qc.invalidateQueries({ queryKey: ['contests', id, 'accounts'] })
    },
  })
}

export interface CleanupStatus {
  status: 'idle' | 'running' | 'completed' | 'failed'
  deleted: number
  failed: number
  errors: string[]
  started_at: string | null
  finished_at: string | null
}

export function useCleanupStatus(contestId: number | undefined, enabled: boolean) {
  return useQuery({
    queryKey: ['contests', contestId, 'cleanup-status'],
    queryFn: () => fetchAPI<CleanupStatus>(`/contests/${contestId}/cleanup-status`),
    enabled: !!contestId && enabled,
    refetchInterval: enabled ? 1000 : false,
  })
}

export function useVerifyPush() {
  return useMutation({
    mutationFn: ({ contestId, accountType }: { contestId: number; accountType: string }) =>
      fetchAPI<VerifyPushResult>(
        `/contests/${contestId}/verify-push?account_type=${accountType}`
      ),
  })
}

// ─── Export Hooks ────────────────────────────────────────────────

export function useCreateOjContests() {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: (contestId: number) =>
      fetchAPI<{ contest: string | null; warmup: string | null; errors: string[] }>(
        `/contests/${contestId}/create-oj-contests`,
        { method: 'POST' }
      ),
    onSuccess: (_, contestId) => {
      qc.invalidateQueries({ queryKey: ['contests', contestId] })
    },
  })
}

export function useUpdateExportFields() {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: ({ id, fields }: { id: number; fields: string[] }) =>
      fetchAPI<{ ok: boolean }>(`/contests/${id}/export-fields`, {
        method: 'PUT',
        body: JSON.stringify(fields),
      }),
    onSuccess: (_, variables) => {
      qc.invalidateQueries({ queryKey: ['contests', variables.id] })
    },
  })
}
