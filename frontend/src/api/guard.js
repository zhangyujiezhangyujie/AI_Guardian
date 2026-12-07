import http from './http'

/** GET /api/guard/config（契约 7.2）。config 可传 { silent: true }，失败时不弹提示。 */
export function getGuardConfig(config) {
  return http.get('/guard/config', config)
}
