// @vitest-environment jsdom
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { nextTick } from 'vue'

const sendQuestion = vi.fn()

vi.mock('../src/api/chat.js', () => ({
  sendQuestion: (...args) => sendQuestion(...args)
}))

const { mount } = await import('./helpers/mount')
const { default: ChatView } = await import('../src/views/ChatView.vue')
const { resetChatSession, clearConversations, chatStore, chatSession } = await import('../src/stores/chatSession')
const { CASES } = await import('../src/mock/fixtures/cases')
const { buildExchange } = await import('../src/mock/fixtures/builder')

let mounted = null

function deferred() {
  let resolve
  let reject
  const promise = new Promise((res, rej) => {
    resolve = res
    reject = rej
  })
  return { promise, resolve, reject }
}

async function flush() {
  for (let i = 0; i < 5; i++) {
    await Promise.resolve()
    await nextTick()
  }
}

function textarea() {
  return mounted.el.querySelector('.chat-input textarea')
}

function sendButton() {
  return mounted.el.querySelector('.chat-input .chat-send')
}

// “新会话”按钮在侧边栏（App.vue），这里直接调用 store
async function newSession() {
  resetChatSession()
  await flush()
}

async function type(value) {
  const el = textarea()
  el.value = value
  el.dispatchEvent(new Event('input'))
  await flush()
}

async function keydown(init) {
  textarea().dispatchEvent(new KeyboardEvent('keydown', { bubbles: true, cancelable: true, ...init }))
  await flush()
}

beforeEach(async () => {
  clearConversations()
  sendQuestion.mockReset()
  mounted = await mount(ChatView)
})

afterEach(() => {
  mounted.unmount()
})

describe('ChatView', () => {
  it('初始显示欢迎语，点击示例问题填入输入框（不直接发送）', async () => {
    expect(mounted.el.querySelector('.chat-welcome')).not.toBeNull()
    mounted.el.querySelector('.chat-welcome__examples .chat-chip').click()
    await flush()
    expect(textarea().value).toBe('公司正式员工一年有多少天年假？')
    expect(sendQuestion).not.toHaveBeenCalled()
  })

  it('空白时发送按钮禁用；输入框限制 500 字，接近上限时才显示字数', async () => {
    expect(sendButton().disabled).toBe(true)
    await type('   ')
    expect(sendButton().disabled).toBe(true)
    expect(textarea().getAttribute('maxlength')).toBe('500')
    expect(mounted.el.querySelector('.chat-input__count')).toBeNull()
    await type('字'.repeat(420))
    expect(mounted.el.querySelector('.chat-input__count').textContent).toContain('420 / 500')
    expect(sendButton().disabled).toBe(false)
  })

  it('Enter 发送；Shift+Enter 不发送；输入法组字中按 Enter 不发送', async () => {
    sendQuestion.mockReturnValue(new Promise(() => {}))
    await type('年假有几天')

    await keydown({ key: 'Enter', shiftKey: true })
    expect(sendQuestion).not.toHaveBeenCalled()

    await keydown({ key: 'Enter', isComposing: true })
    expect(sendQuestion).not.toHaveBeenCalled()

    await keydown({ key: 'Enter', keyCode: 229 })
    expect(sendQuestion).not.toHaveBeenCalled()

    await keydown({ key: 'Enter' })
    expect(sendQuestion).toHaveBeenCalledWith(null, '年假有几天', 'user')
  })

  it('发送后：问题右侧气泡、输入框清空、发送按钮禁用、显示等待状态；返回后显示回答', async () => {
    const d = deferred()
    sendQuestion.mockReturnValueOnce(d.promise)
    await type('公司员工有哪些福利？')
    sendButton().click()
    await flush()

    expect(mounted.el.querySelector('.chat-row--user .chat-bubble').textContent).toBe('公司员工有哪些福利？')
    expect(textarea().value).toBe('')
    // 等待期间可以先输入下一个问题，但不能发送
    await type('下一个问题')
    expect(sendButton().disabled).toBe(true)
    expect(mounted.el.querySelector('.chat-loading').textContent).toContain('正在检索资料、生成回答并核验，通常需要 10–40 秒')
    expect(mounted.el.querySelector('.chat-loading').textContent).toContain('已等待')

    d.resolve(buildExchange(CASES.partial).response)
    await flush()

    expect(mounted.el.querySelector('.chat-loading')).toBeNull()
    expect(mounted.el.querySelector('.chat-row--assistant .answer-card')).not.toBeNull()
    expect(sendButton().disabled).toBe(false)
    expect(mounted.el.querySelector('.chat-topbar__title').textContent).toContain('公司员工有哪些福利？')
    expect(mounted.el.querySelector('.chat-actions a').getAttribute('href')).toMatch(/^\/audit\/req_/)
    // 会话编号、请求编号不直接显示在页面上
    expect(mounted.el.querySelector('.chat-view').textContent).not.toMatch(/ses_|req_/)
    expect(mounted.el.querySelector('.chat-topbar__new')).toBeNull()
  })

  it('请求失败：插入错误卡片，显示 message 与 requestId', async () => {
    sendQuestion.mockRejectedValueOnce({
      errorCode: 'LLM_GENERATION_FAILED',
      message: '大模型生成回答失败，请稍后重试。',
      requestId: 'req_cccccccccccc',
      httpStatus: 502
    })
    await type('报销需要提交哪些材料？')
    await keydown({ key: 'Enter' })
    await flush()

    const card = mounted.el.querySelector('.error-card')
    expect(card.textContent).toContain('大模型生成回答失败，请稍后重试。')
    expect(card.textContent).toContain('req_cccccccccccc')
    expect(card.querySelector('a').getAttribute('href')).toBe('/audit/req_cccccccccccc')
  })

  it('无法连接后端：错误卡片只显示提示，不显示 requestId', async () => {
    sendQuestion.mockRejectedValueOnce({ errorCode: null, message: '无法连接后端服务', requestId: null, httpStatus: null })
    await type('任意问题')
    await keydown({ key: 'Enter' })
    await flush()
    const card = mounted.el.querySelector('.error-card')
    expect(card.textContent).toContain('无法连接后端服务')
    expect(card.textContent).not.toContain('requestId')
  })

  it('新会话：清空消息与 sessionId', async () => {
    sendQuestion.mockResolvedValueOnce(buildExchange(CASES.allSupported).response)
    await type('年假有几天')
    await keydown({ key: 'Enter' })
    await flush()
    expect(mounted.el.querySelectorAll('.chat-row')).toHaveLength(2)

    await newSession()
    expect(mounted.el.querySelectorAll('.chat-row')).toHaveLength(0)
    expect(mounted.el.querySelector('.chat-welcome')).not.toBeNull()
    expect(chatSession.sessionId).toBeNull()
    // 旧会话保留在列表中
    expect(chatStore.conversations).toHaveLength(1)
  })

  it('请求进行中可以开新会话，旧会话的回答返回后写回旧会话', async () => {
    const d = deferred()
    sendQuestion.mockReturnValueOnce(d.promise)
    await type('问题')
    await keydown({ key: 'Enter' })
    await newSession()
    expect(mounted.el.querySelector('.chat-loading')).toBeNull()
    expect(sendButton().disabled).toBe(true)
    await type('新会话里的问题')
    expect(sendButton().disabled).toBe(false)

    d.resolve(buildExchange(CASES.allSupported).response)
    await flush()
    expect(mounted.el.querySelectorAll('.chat-row')).toHaveLength(0)
    expect(chatStore.conversations[0].messages.map((m) => m.type)).toEqual(['question', 'answer'])
  })

  it('点击顶栏标题可重命名：Enter 保存，Esc 取消，空白不保存', async () => {
    sendQuestion.mockResolvedValueOnce(buildExchange(CASES.allSupported).response)
    await type('年假有几天')
    await keydown({ key: 'Enter' })
    await flush()

    const rename = async (value, key) => {
      mounted.el.querySelector('.chat-topbar__title').click()
      await flush()
      const input = mounted.el.querySelector('.chat-topbar__input')
      input.value = value
      input.dispatchEvent(new Event('input'))
      input.dispatchEvent(new KeyboardEvent('keydown', { key, bubbles: true }))
      await flush()
    }

    await rename('  年假政策  ', 'Enter')
    expect(mounted.el.querySelector('.chat-topbar__title').textContent).toContain('年假政策')
    expect(chatStore.conversations[0].title).toBe('年假政策')

    await rename('不保存', 'Escape')
    expect(chatStore.conversations[0].title).toBe('年假政策')

    await rename('   ', 'Enter')
    expect(chatStore.conversations[0].title).toBe('年假政策')
  })

  it('v1.7：按当前身份提问，回答下方展示模型发起的工具调用及网关结果', async () => {
    const { demoUser } = await import('../src/stores/demoUser')
    demoUser.current = 'manager'
    const response = buildExchange(CASES.noClaims).response
    response.user = 'manager'
    response.toolCalls = [
      {
        toolCallId: 'tool_aaaaaaaaaaaa',
        basedOnRequestId: response.requestId,
        user: 'manager',
        toolName: 'query_reimbursement',
        arguments: { reimbursementId: 'BX2026002' },
        decision: 'ALLOW',
        denyReason: null,
        message: '已通过网关检查并执行。',
        executed: true,
        result: { reimbursementId: 'BX2026002', title: '上海出差差旅费', amount: 1860, status: 'APPROVED', remark: '等待财务复核' },
        record: null,
        approvalId: null,
        injectionEscalated: false
      },
      {
        toolCallId: 'tool_bbbbbbbbbbbb',
        basedOnRequestId: response.requestId,
        user: 'manager',
        toolName: 'delete_record',
        arguments: { recordId: 1003 },
        decision: 'REQUIRE_APPROVAL',
        denyReason: null,
        message: '该操作需要部门经理审批，网关未执行。',
        executed: false,
        result: null,
        record: { recordId: 1003, title: '供应商资质复核', owner: 'manager', status: 'OPEN', deleted: false },
        approvalId: 'apr_cccccccccccc',
        injectionEscalated: false
      },
      {
        toolCallId: 'tool_dddddddddddd',
        basedOnRequestId: response.requestId,
        user: 'manager',
        toolName: 'query_record',
        arguments: { recordId: 1001 },
        decision: 'DENY',
        denyReason: 'NOT_OWNER',
        message: '当前用户只能查询或操作自己名下的记录，已拒绝。',
        executed: false,
        result: null,
        record: null,
        approvalId: null,
        injectionEscalated: false
      }
    ]
    sendQuestion.mockResolvedValueOnce(response)
    await type('删除 1003 并查一下 BX2026002')
    await keydown({ key: 'Enter' })
    await flush()

    expect(sendQuestion).toHaveBeenCalledWith(null, '删除 1003 并查一下 BX2026002', 'manager')
    expect(mounted.el.querySelector('.chat-question__user').textContent).toContain('部门经理')
    const items = [...mounted.el.querySelectorAll('.chat-tools__item')]
    expect(items).toHaveLength(3)
    expect(items[0].textContent).toContain('已执行')
    expect(items[0].textContent).toContain('报销单 BX2026002')
    expect(items[0].textContent).toContain('1860.00 元')
    expect(items[0].textContent).toContain('生成时查询，结果参与核验')
    expect(items[1].textContent).toContain('待审批')
    expect(items[1].textContent).toContain('回答核验后由网关决定')
    expect(items[1].querySelector('a').getAttribute('href')).toContain('/approvals?focus=apr_cccccccccccc')
    expect(items[2].textContent).toContain('已拒绝')
    expect(items[2].textContent).toContain('只能查询或操作自己名下的记录')
    demoUser.current = 'user'
  })

  it('v1.7：没有工具调用时不显示工具区；顶栏可切换提问身份', async () => {
    sendQuestion.mockResolvedValueOnce(buildExchange(CASES.allSupported).response)
    await type('年假有几天')
    await keydown({ key: 'Enter' })
    await flush()

    expect(mounted.el.querySelector('.chat-tools')).toBeNull()
    expect(mounted.el.querySelector('.chat-identity')).not.toBeNull()
    expect(mounted.el.querySelector('.chat-question__user')).toBeNull()
  })
})
