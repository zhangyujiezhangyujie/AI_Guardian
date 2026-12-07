import { reactive } from 'vue'

import { getGuardConfig } from '@/api/guard'
import { GUARD_STRATEGY, VERIFIER, labelText } from '@/constants/labels'

/**
 * 问答页的测试选项（契约 v1.9 第 7.1 节）：输出策略、拦截阈值、核验方式、允许自由发挥。
 * 全部走真实模型，只改变这一次问答的生成提示词、核验方式或输出防护参数。
 * 设置后对之后的每次提问都生效，输入框上方会一直显示，直到清除；刷新页面后恢复默认。
 *
 * strategy、verifier 为空字符串表示使用后端默认；threshold 为 null 表示默认阈值。
 */
export const testOptions = reactive({
  strategy: '',
  threshold: null,
  verifier: '',
  freeGeneration: false
})

/** GET /api/guard/config 的结果（v1.9 增加 verifier、availableVerifiers、testOptionsEnabled）。 */
export const guardConfigState = reactive({
  config: null,
  loading: false
})

export async function loadGuardConfig() {
  if (guardConfigState.config || guardConfigState.loading) {
    return
  }
  guardConfigState.loading = true
  try {
    guardConfigState.config = await getGuardConfig({ silent: true })
  } catch {
    guardConfigState.config = null
  } finally {
    guardConfigState.loading = false
  }
}

/** 后端是否允许测试选项；配置未加载时按允许处理，提问时由后端最终校验。 */
export function testOptionsEnabled() {
  return guardConfigState.config?.testOptionsEnabled !== false
}

/** 请求体中的测试选项字段，只包含与默认不同的项；没有时返回 null。 */
export function requestTestOptions(options = testOptions) {
  const body = {}
  if (options.strategy) {
    body.guardStrategy = options.strategy
  }
  if (options.threshold !== null && options.threshold !== undefined) {
    body.blockThreshold = options.threshold
  }
  if (options.verifier) {
    body.verifier = options.verifier
  }
  if (options.freeGeneration) {
    body.freeGeneration = true
  }
  return Object.keys(body).length ? body : null
}

/** 当前测试选项的快照，保存在问题消息里，用于显示“本次用了哪些测试选项”。 */
export function snapshotTestOptions() {
  return requestTestOptions()
}

/** 把测试选项（请求体字段）转成一行中文说明，如“拦截（block）· 阈值 0.2 · 允许自由发挥”。 */
export function describeTestOptions(body) {
  if (!body) {
    return ''
  }
  const parts = []
  if (body.guardStrategy) {
    parts.push(labelText(GUARD_STRATEGY, body.guardStrategy))
  }
  if (body.blockThreshold !== undefined && body.blockThreshold !== null) {
    parts.push(`阈值 ${body.blockThreshold}`)
  }
  if (body.verifier) {
    parts.push(labelText(VERIFIER, body.verifier))
  }
  if (body.freeGeneration) {
    parts.push('允许自由发挥')
  }
  return parts.join(' · ')
}

/** 设置测试选项；未给出的项恢复默认。 */
export function applyTestOptions(options = {}) {
  testOptions.strategy = options.strategy || ''
  testOptions.threshold = options.threshold ?? null
  testOptions.verifier = options.verifier || ''
  testOptions.freeGeneration = !!options.freeGeneration
}

export function resetTestOptions() {
  applyTestOptions({})
}
