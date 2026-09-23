import { request } from './http'

import type { FieldDef, FieldTemplate } from '@/types/templates'

/** GET /api/registrations/templates */
export function listTemplates(): Promise<FieldTemplate[]> {
  return request<FieldTemplate[]>('/api/registrations/templates')
}

/** POST /api/registrations/templates */
export function createTemplate(data: { name: string; fields: FieldDef[] }): Promise<FieldTemplate> {
  return request<FieldTemplate>('/api/registrations/templates', {
    method: 'POST',
    body: JSON.stringify(data),
  })
}

/** PUT /api/registrations/templates/{id} */
export function updateTemplate(
  id: number,
  data: { name: string; fields: FieldDef[] },
): Promise<FieldTemplate> {
  return request<FieldTemplate>(`/api/registrations/templates/${id}`, {
    method: 'PUT',
    body: JSON.stringify(data),
  })
}

/** DELETE /api/registrations/templates/{id} */
export function deleteTemplate(id: number): Promise<void> {
  return request<void>(`/api/registrations/templates/${id}`, { method: 'DELETE' })
}
