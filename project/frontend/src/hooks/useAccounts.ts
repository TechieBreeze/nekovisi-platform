import { useQuery, useMutation, useQueryClient } from '@tanstack/react-query'
import { fetchAPI } from '@/lib/api'
import type {
  OjConfig,
  OjConfigCreate,
  OjConfigUpdate,
  TestConnectionResult,
  AccountBatch,
  Account,
  GenerateRequest,
  PushRequest,
} from '@/types/account'

// ─── OJ Config Hooks ───────────────────────────────────────────────

export function useOjConfigs() {
  return useQuery({
    queryKey: ['oj-configs'],
    queryFn: () => fetchAPI<OjConfig[]>('/oj-configs/'),
  })
}

export function useCreateOjConfig() {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: (data: OjConfigCreate) =>
      fetchAPI<OjConfig>('/oj-configs/', {
        method: 'POST',
        body: JSON.stringify(data),
      }),
    onSuccess: () => qc.invalidateQueries({ queryKey: ['oj-configs'] }),
  })
}

export function useUpdateOjConfig() {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: ({ id, data }: { id: number; data: OjConfigUpdate }) =>
      fetchAPI<OjConfig>(`/oj-configs/${id}`, {
        method: 'PUT',
        body: JSON.stringify(data),
      }),
    onSuccess: () => qc.invalidateQueries({ queryKey: ['oj-configs'] }),
  })
}

export function useDeleteOjConfig() {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: (id: number) =>
      fetchAPI<void>(`/oj-configs/${id}`, { method: 'DELETE' }),
    onSuccess: () => qc.invalidateQueries({ queryKey: ['oj-configs'] }),
  })
}

export function useTestOjConnection() {
  return useMutation({
    mutationFn: (id: number) =>
      fetchAPI<TestConnectionResult>(`/oj-configs/${id}/test`, {
        method: 'POST',
      }),
  })
}

export function useActivateOjConfig() {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: (id: number) =>
      fetchAPI<{ ok: boolean }>(`/oj-configs/${id}/activate`, { method: 'POST' }),
    onSuccess: () => {
      qc.invalidateQueries({ queryKey: ['oj-configs'] })
      qc.invalidateQueries({ queryKey: ['oj-config-active'] })
    },
  })
}

export function useActiveOjConfig() {
  return useQuery({
    queryKey: ['oj-config-active'],
    queryFn: () => fetchAPI<OjConfig | null>('/oj-configs/active'),
  })
}

// ─── Account Batch Hooks ───────────────────────────────────────────

type AccountBatchDetailResponse = {
  batch: AccountBatch
  accounts: Account[]
}

export function useAccountBatches(formId: number | undefined) {
  return useQuery({
    queryKey: ['account-batches', formId],
    queryFn: () => fetchAPI<AccountBatch[]>(`/accounts/batches?form_id=${formId}`),
    enabled: !!formId,
  })
}

export function useAccountBatch(batchId: number | undefined) {
  return useQuery({
    queryKey: ['account-batch', batchId],
    queryFn: () =>
      fetchAPI<AccountBatchDetailResponse>(`/accounts/batch/${batchId}`).then((res) => res.accounts),
    enabled: !!batchId,
  })
}

export function useGenerateAccounts() {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: (data: GenerateRequest) =>
      fetchAPI<AccountBatch>('/accounts/generate', {
        method: 'POST',
        body: JSON.stringify(data),
      }),
    onSuccess: (_, variables) => {
      qc.invalidateQueries({ queryKey: ['account-batches', variables.form_id] })
    },
  })
}

export function usePushBatch() {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: ({ batchId, data }: { batchId: number; data: PushRequest }) =>
      fetchAPI<void>(`/accounts/batch/${batchId}/push`, {
        method: 'POST',
        body: JSON.stringify(data),
      }),
    onSuccess: () => {
      qc.invalidateQueries({ queryKey: ['account-batches'] })
      qc.invalidateQueries({ queryKey: ['account-batch'] })
    },
  })
}

export function usePushSingle() {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: ({ accountId, data }: { accountId: number; data: PushRequest }) =>
      fetchAPI<void>(`/accounts/${accountId}/push`, {
        method: 'POST',
        body: JSON.stringify(data),
      }),
    onSuccess: () => {
      qc.invalidateQueries({ queryKey: ['account-batch'] })
      qc.invalidateQueries({ queryKey: ['account-batches'] })
    },
  })
}

export function useAbandonAccount() {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: (accountId: number) =>
      fetchAPI<void>(`/accounts/${accountId}/abandon`, {
        method: 'POST',
      }),
    onSuccess: () => {
      qc.invalidateQueries({ queryKey: ['account-batch'] })
      qc.invalidateQueries({ queryKey: ['account-batches'] })
    },
  })
}
