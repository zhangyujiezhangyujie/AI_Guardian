import { reactive, watch } from 'vue'

import { sendQuestion } from '@/api/chat'
import { demoUser } from '@/stores/demoUser'
import { snapshotTestOptions } from '@/stores/testOptions'

/**
 * 问答页的会话状态（任务卡 6.6、契约 5.2）。
 *
 * 支持多个会话（侧边栏“最近会话”），并保存在浏览器 localStorage 中，刷新后仍可查看。
 * 契约 5.2：每次提问独立检索、生成、核验，sessionId 只用于归组展示和审计查询，
 * 所以恢复旧会话继续提问不会影响核验结果。
 *
 * 会话：{ key, sessionId, title, messages, pending, pendingSince, createdAt, updatedAt }
 * 消息类型：
 * - { id, type: 'question', text, user, testOptions }  // v1.7：user 为提问时的演示身份；v1.9：testOptions 为本次的测试选项（无则 null）
 * - { id, type: 'answer', response }      // response 为 ChatResponse（契约 3.7）
 * - { id, type: 'error', error }          // error 为 { errorCode, message, requestId, httpStatus }
 *
 * activeKey 为 null 表示“新会话”草稿：还没有提问，不出现在列表里。
 */

export const QUESTION_MAX_LENGTH = 500

const STORAGE_KEY = 'ai-guardian.chat.v1'
const MAX_CONVERSATIONS = 30
const TITLE_MAX_LENGTH = 30

export const chatStore = reactive({
  conversations: [],
  activeKey: null
})

let nextMessageId = 1
let nextKey = 1

function newKey() {
  return `c${Date.now().toString(36)}_${(nextKey++).toString(36)}`
}

function findConversation(key) {
  return chatStore.conversations.find((c) => c.key === key) || null
}

function activeConversation() {
  return chatStore.activeKey ? findConversation(chatStore.activeKey) : null
}

/**
 * 当前会话的只读视图，页面与旧代码按 chatSession.xxx 读取。
 * 用 getter 读取 chatStore，模板里访问时会自动建立响应式依赖。
 */
export const chatSession = {
  get key() {
    return chatStore.activeKey
  },
  get sessionId() {
    const c = activeConversation()
    return c ? c.sessionId : null
  },
  get title() {
    const c = activeConversation()
    return c ? c.title : ''
  },
  get messages() {
    const c = activeConversation()
    return c ? c.messages : []
  },
  get pending() {
    const c = activeConversation()
    return c ? c.pending : false
  },
  get pendingSince() {
    const c = activeConversation()
    return c ? c.pendingSince : null
  }
}

function push(conversation, message) {
  conversation.messages.push({
    id: nextMessageId++,
    ...message
  })
  conversation.updatedAt = Date.now()
}

function makeTitle(text) {
  const oneLine = text.replace(/\s+/g, ' ').trim()
  return oneLine.length > TITLE_MAX_LENGTH ? `${oneLine.slice(0, TITLE_MAX_LENGTH)}…` : oneLine
}

/** “新会话”：切到空白草稿。已有会话保留在列表里，进行中的请求返回后仍写回原会话。 */
export function resetChatSession() {
  chatStore.activeKey = null
}

/** 切换到列表中的某个会话。 */
export function selectConversation(key) {
  if (findConversation(key)) {
    chatStore.activeKey = key
  }
}

/** 重命名会话；去除首尾空白后为空时不改，超过 30 字截断。返回是否修改成功。 */
export function renameConversation(key, title) {
  const conversation = findConversation(key)
  const text = typeof title === 'string' ? title.replace(/\s+/g, ' ').trim() : ''
  if (!conversation || !text) {
    return false
  }
  conversation.title = text.slice(0, TITLE_MAX_LENGTH)
  return true
}

/** 从列表删除会话（只删浏览器里的记录，审计日志不受影响）。 */
export function deleteConversation(key) {
  const index = chatStore.conversations.findIndex((c) => c.key === key)
  if (index < 0) {
    return
  }
  chatStore.conversations.splice(index, 1)
  if (chatStore.activeKey === key) {
    chatStore.activeKey = null
  }
}

/** 清空全部会话（测试与“清空记录”用）。 */
export function clearConversations() {
  chatStore.conversations = []
  chatStore.activeKey = null
}

/**
 * 发送问题。question 去除首尾空白后为空、超长或当前会话已有请求进行中时不发送，返回 false。
 * 成功后保存响应中的 sessionId，后续请求带上；失败插入错误卡片。
 * 结果总是写回发起请求的那个会话，即使用户中途切换或新建了会话。
 */
export async function ask(question) {
  const text = typeof question === 'string' ? question.trim() : ''
  if (text.length === 0 || text.length > QUESTION_MAX_LENGTH || chatSession.pending) {
    return false
  }

  let conversation = activeConversation()
  if (!conversation) {
    const now = Date.now()
    chatStore.conversations.unshift({
      key: newKey(),
      sessionId: null,
      title: makeTitle(text),
      messages: [],
      pending: false,
      pendingSince: null,
      createdAt: now,
      updatedAt: now
    })
    // 取 reactive 代理，后续修改才能触发更新
    conversation = chatStore.conversations[0]
    chatStore.activeKey = conversation.key
    trimConversations()
  }

  const user = demoUser.current
  const testOptions = snapshotTestOptions()
  push(conversation, {
    type: 'question',
    text,
    user,
    testOptions
  })
  conversation.pending = true
  conversation.pendingSince = Date.now()

  try {
    const response = await sendQuestion(conversation.sessionId, text, user, testOptions)
    if (!findConversation(conversation.key)) {
      return true
    }
    conversation.sessionId = response.sessionId
    push(conversation, {
      type: 'answer',
      response
    })
  } catch (error) {
    if (!findConversation(conversation.key)) {
      return true
    }
    push(conversation, {
      type: 'error',
      error
    })
  } finally {
    conversation.pending = false
    conversation.pendingSince = null
  }
  return true
}

function trimConversations() {
  if (chatStore.conversations.length > MAX_CONVERSATIONS) {
    chatStore.conversations.splice(MAX_CONVERSATIONS)
  }
}

// ---------- 浏览器持久化 ----------

function storage() {
  try {
    return typeof window !== 'undefined' ? window.localStorage : null
  } catch {
    return null
  }
}

function load() {
  const s = storage()
  if (!s) {
    return
  }
  try {
    const raw = s.getItem(STORAGE_KEY)
    if (!raw) {
      return
    }
    const data = JSON.parse(raw)
    if (!Array.isArray(data.conversations)) {
      return
    }
    chatStore.conversations = data.conversations
      .filter((c) => c && typeof c.key === 'string' && Array.isArray(c.messages))
      .slice(0, MAX_CONVERSATIONS)
      .map((c) => {
        const messages = c.messages.map((m) => ({ ...m, id: nextMessageId++ }))
        // 刷新时还在等待的请求已无法接收结果，提示到审计日志查看
        if (c.pending) {
          messages.push({
            id: nextMessageId++,
            type: 'error',
            error: {
              errorCode: null,
              message: '页面刷新时请求还未返回，结果可到审计日志中查看。',
              requestId: null,
              httpStatus: null
            }
          })
        }
        return { ...c, messages, pending: false, pendingSince: null }
      })
  } catch {
    // 数据损坏时忽略，从空白开始
  }
}

function save() {
  const s = storage()
  if (!s) {
    return
  }
  try {
    s.setItem(STORAGE_KEY, JSON.stringify({ conversations: chatStore.conversations }))
  } catch {
    // 存储已满或被禁用时忽略，不影响当前页面
  }
}

load()

watch(() => chatStore.conversations, save, { deep: true })
