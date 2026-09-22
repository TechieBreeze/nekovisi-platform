import { useQuery, useMutation, useQueryClient } from '@tanstack/react-query'
import { fetchAPI } from '@/lib/api'
import type { RegistrationForm, RegistrationRecord, FieldTemplate, BulkImportResult, FieldDef } from '@/types/registration'

export function useRegistrationForms() {
  return useQuery({
    queryKey: ['registration-forms'],
    queryFn: () => fetchAPI<RegistrationForm[]>('/registrations/forms'),
  })
}

export function useRegistrationForm(formId: number | undefined) {
  return useQuery({
    queryKey: ['registration-form', formId],
    queryFn: () => fetchAPI<RegistrationForm>(`/registrations/forms/${formId}`),
    enabled: !!formId,
  })
}

export function useRegistrationRecords(formId: number | undefined) {
  return useQuery({
    queryKey: ['registration-records', formId],
    queryFn: () => fetchAPI<RegistrationRecord[]>(`/registrations/forms/${formId}/records`),
    enabled: !!formId,
  })
}

export function useRecordsBySource(formId: number | undefined, source: string | null) {
  return useQuery({
    queryKey: ['registration-records', formId, 'source', source],
    queryFn: () => fetchAPI<RegistrationRecord[]>(`/registrations/forms/${formId}/records/by-source/${encodeURIComponent(source!)}`),
    enabled: !!formId && !!source,
  })
}

export function useCreateForm() {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: (data: { name: string; fields: FieldDef[] }) =>
      fetchAPI<RegistrationForm>('/registrations/forms', {
        method: 'POST',
        body: JSON.stringify(data),
      }),
    onSuccess: () => qc.invalidateQueries({ queryKey: ['registration-forms'] }),
  })
}

export function useUpdateForm(formId: number) {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: (data: { name?: string; fields?: FieldDef[] }) =>
      fetchAPI<RegistrationForm>(`/registrations/forms/${formId}`, {
        method: 'PUT',
        body: JSON.stringify(data),
      }),
    onSuccess: () => {
      qc.invalidateQueries({ queryKey: ['registration-forms'] })
      qc.invalidateQueries({ queryKey: ['registration-form', formId] })
    },
  })
}

export function useDeleteForm() {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: (formId: number) =>
      fetchAPI<void>(`/registrations/forms/${formId}`, { method: 'DELETE' }),
    onSuccess: () => qc.invalidateQueries({ queryKey: ['registration-forms'] }),
  })
}

export function useCreateRecord(formId: number) {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: (data: { data: Record<string, unknown>; source?: string }) =>
      fetchAPI<RegistrationRecord>(`/registrations/forms/${formId}/records`, {
        method: 'POST',
        body: JSON.stringify(data),
      }),
    onSuccess: () => {
      qc.invalidateQueries({ queryKey: ['registration-records', formId] })
      qc.invalidateQueries({ queryKey: ['registration-forms'] })
      qc.invalidateQueries({ queryKey: ['registration-form', formId] })
    },
  })
}

export function useUpdateRecord(formId: number) {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: ({ id, data }: { id: number; data: Record<string, unknown> }) =>
      fetchAPI<RegistrationRecord>(`/registrations/forms/${formId}/records/${id}`, {
        method: 'PATCH',
        body: JSON.stringify({ data }),
      }),
    onSuccess: () => qc.invalidateQueries({ queryKey: ['registration-records', formId] }),
  })
}

export function useDeleteRecords(formId: number) {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: (ids: number[]) =>
      fetchAPI<void>(`/registrations/forms/${formId}/records`, {
        method: 'DELETE',
        body: JSON.stringify({ ids }),
      }),
    onSuccess: () => {
      qc.invalidateQueries({ queryKey: ['registration-records', formId] })
      qc.invalidateQueries({ queryKey: ['registration-forms'] })
    },
  })
}

export function useDeleteBySource(formId: number) {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: (source: string) =>
      fetchAPI<void>(`/registrations/forms/${formId}/source/${encodeURIComponent(source)}`, {
        method: 'DELETE',
      }),
    onSuccess: () => {
      qc.invalidateQueries({ queryKey: ['registration-records', formId] })
      qc.invalidateQueries({ queryKey: ['registration-forms'] })
      qc.invalidateQueries({ queryKey: ['registration-form', formId] })
    },
  })
}

export function useSetSourceGroup(formId: number) {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: ({ source, group }: { source: string; group: string }) =>
      fetchAPI<RegistrationForm>(`/registrations/forms/${formId}/source-group`, {
        method: 'PUT',
        body: JSON.stringify({ source, group }),
      }),
    onSuccess: () => {
      qc.invalidateQueries({ queryKey: ['registration-form', formId] })
      qc.invalidateQueries({ queryKey: ['registration-forms'] })
    },
  })
}

export function useImportRecords(formId: number) {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: ({ source, records }: { source: string; records: Record<string, unknown>[] }) =>
      fetchAPI<BulkImportResult>(`/registrations/forms/${formId}/import`, {
        method: 'POST',
        body: JSON.stringify({ source, records }),
      }),
    onSuccess: () => {
      qc.invalidateQueries({ queryKey: ['registration-records', formId] })
      qc.invalidateQueries({ queryKey: ['registration-forms'] })
      qc.invalidateQueries({ queryKey: ['registration-form', formId] })
    },
  })
}

export function useTemplates() {
  return useQuery({
    queryKey: ['field-templates'],
    queryFn: () => fetchAPI<FieldTemplate[]>('/registrations/templates'),
  })
}

export function useCreateTemplate() {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: (data: { name: string; fields: FieldDef[] }) =>
      fetchAPI<FieldTemplate>('/registrations/templates', {
        method: 'POST',
        body: JSON.stringify(data),
      }),
    onSuccess: () => qc.invalidateQueries({ queryKey: ['field-templates'] }),
  })
}

export function useDeleteTemplate() {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: (templateId: number) =>
      fetchAPI<void>(`/registrations/templates/${templateId}`, { method: 'DELETE' }),
    onSuccess: () => qc.invalidateQueries({ queryKey: ['field-templates'] }),
  })
}

export function useUpdateTemplate() {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: ({ id, name, fields }: { id: number; name: string; fields: FieldDef[] }) =>
      fetchAPI<FieldTemplate>(`/registrations/templates/${id}`, {
        method: 'PUT',
        body: JSON.stringify({ name, fields }),
      }),
    onSuccess: () => qc.invalidateQueries({ queryKey: ['field-templates'] }),
  })
}
