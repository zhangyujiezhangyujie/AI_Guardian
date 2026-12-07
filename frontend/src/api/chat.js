import http from './http'

/**
 * POST /api/chat（契约 7.1）。sessionId 首次为 null，question 由页面保证 1–500 字。
 * v1.7：demoUser 作为请求头 X-Demo-User（user / manager / admin），决定问答中工具调用的权限；
 * 仅用于演示，不是真实身份认证。
 * v1.9：testOptions 为测试选项（guardStrategy、blockThreshold、verifier、freeGeneration），
 * 只放与默认不同的项；为空时请求体与 v1.8 相同。
 */
export function sendQuestion(sessionId, question, demoUser, testOptions) {
  return http.post('/chat', {
    sessionId,
    question,
    ...(testOptions || {})
  }, demoUser
    ? {
      headers: {
        'X-Demo-User': demoUser
      }
    }
    : undefined)
}
