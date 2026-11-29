// @vitest-environment jsdom
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { nextTick } from 'vue'

vi.mock('../src/api/chat.js', () => ({
  sendQuestion: vi.fn(async () => ({ requestId: 'req_bbbbbbbbbbbb', sessionId: 'ses_aaaaaaaaaaaa' }))
}))

const STORAGE_KEY = 'ai-guardian.chat.v1'

async function freshStore() {
  vi.resetModules()
  return import('../src/stores/chatSession')
}

beforeEach(() => {
  window.localStorage.clear()
})

describe('chatSession 浏览器持久化', () => {
  it('提问后写入 localStorage，重新加载后会话仍在，默认停在空白新会话', async () => {
    const first = await freshStore()
    await first.ask('公司员工有哪些福利？')
    await nextTick()
    expect(JSON.parse(window.localStorage.getItem(STORAGE_KEY)).conversations).toHaveLength(1)

    const second = await freshStore()
    expect(second.chatStore.conversations).toHaveLength(1)
    expect(second.chatStore.conversations[0].sessionId).toBe('ses_aaaaaaaaaaaa')
    expect(second.chatSession.key).toBeNull()
  })

  it('刷新时仍在等待的会话：补一条提示，pending 复位', async () => {
    window.localStorage.setItem(STORAGE_KEY, JSON.stringify({
      conversations: [{
        key: 'c1',
        sessionId: null,
        title: '问题',
        messages: [{ id: 1, type: 'question', text: '问题' }],
        pending: true,
        pendingSince: 1
      }]
    }))
    const store = await freshStore()
    const c = store.chatStore.conversations[0]
    expect(c.pending).toBe(false)
    expect(c.messages.map((m) => m.type)).toEqual(['question', 'error'])
    expect(c.messages[1].error.message).toContain('审计日志')
  })

  it('存储内容损坏时从空白开始', async () => {
    window.localStorage.setItem(STORAGE_KEY, '{not json')
    const store = await freshStore()
    expect(store.chatStore.conversations).toEqual([])
  })
})
