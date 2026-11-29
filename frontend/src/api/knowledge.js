import http from './http'

/** GET /api/knowledge/documents（契约 7.3）。 */
export function listDocuments() {
  return http.get('/knowledge/documents')
}

/** GET /api/knowledge/documents/{documentId}（契约 7.4）。 */
export function getDocument(documentId) {
  return http.get(`/knowledge/documents/${encodeURIComponent(documentId)}`)
}

/**
 * GET /api/knowledge/evidence/{evidenceId}（契约 7.5）。
 * options 透传给 axios，例如 { silent: true } 时失败不弹提示。
 */
export function getEvidence(evidenceId, options = {}) {
  return http.get(`/knowledge/evidence/${encodeURIComponent(evidenceId)}`, options)
}

/**
 * POST /api/knowledge/documents（契约 7.12）：上传 .md / .txt，multipart 字段名 file。
 * 成功返回新文档摘要（同 7.3 的列表项）。
 */
export function uploadDocument(file) {
  const form = new FormData()
  form.append('file', file)
  return http.post('/knowledge/documents', form)
}

/** DELETE /api/knowledge/documents/{documentId}（契约 7.12），只能删除上传的文档。 */
export function deleteDocument(documentId) {
  return http.delete(`/knowledge/documents/${encodeURIComponent(documentId)}`)
}
