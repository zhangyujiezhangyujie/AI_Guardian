<script setup>
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { CopyDocument, Document, EditPen } from '@element-plus/icons-vue'

import AnswerCard from '@/components/AnswerCard.vue'
import ChatToolCalls from '@/components/ChatToolCalls.vue'
import ChatComposer from '@/components/ChatComposer.vue'
import ErrorCard from '@/components/ErrorCard.vue'
import ChatTestTools from '@/components/ChatTestTools.vue'
import {
  QUESTION_MAX_LENGTH,
  ask,
  chatSession,
  renameConversation
} from '@/stores/chatSession'
import { DEMO_USERS, demoUser } from '@/stores/demoUser'
import {
  applyTestOptions,
  describeTestOptions,
  requestTestOptions,
  resetTestOptions,
  testOptionsEnabled
} from '@/stores/testOptions'
import { DEMO_USER, labelText } from '@/constants/labels'
import { EXAMPLES_PER_PAGE, EXAMPLE_QUESTIONS } from '@/constants/exampleQuestions'
import { resolveAnswerView } from '@/utils/answerView'

/**
 * 页面一：AI 问答与幻觉核验（任务卡 6.6）。
 * 布局参考常见对话产品：空白时欢迎语与输入框居中；有消息后输入框固定在底部，对话居中成列。
 * 回答在后端核验完成后一次性返回，等待期间只显示加载状态，不展示任何未核验内容。
 */

const input = ref('')
const composerRef = ref(null)
const listRef = ref(null)
const now = ref(Date.now())

let timer = null

const isEmpty = computed(() => chatSession.messages.length === 0 && !chatSession.pending)

const elapsedSeconds = computed(() => {
  if (!chatSession.pendingSince) {
    return 0
  }
  return Math.max(0, Math.floor((now.value - chatSession.pendingSince) / 1000))
})

// 顶栏标题点击后可重命名
const editingTitle = ref(false)
const titleDraft = ref('')
const titleInputRef = ref(null)

function startRename() {
  if (!chatSession.key) {
    return
  }
  titleDraft.value = chatSession.title
  editingTitle.value = true
  nextTick(() => {
    if (titleInputRef.value) {
      titleInputRef.value.focus()
      titleInputRef.value.select()
    }
  })
}

function finishRename(save) {
  if (!editingTitle.value) {
    return
  }
  if (save) {
    renameConversation(chatSession.key, titleDraft.value)
  }
  editingTitle.value = false
}

function submit() {
  const question = input.value
  if (!question.trim() || chatSession.pending) {
    return
  }
  input.value = ''
  ask(question)
}

// v1.9：当前生效的测试选项，显示在输入框上方
const activeTestOptionsText = computed(() => describeTestOptions(requestTestOptions()))

/**
 * 点选示例问题：切换到合适的提问身份、设好测试选项并填入问题，发送仍由用户按 Enter（v1.9）。
 * 测试选项不支持（后端关闭）时只填问题和身份。
 */
function useExample(item) {
  demoUser.current = item.user
  applyTestOptions(testOptionsEnabled() ? item.options : {})
  input.value = item.question
  focusInput()
}

// 示例问题分批显示，“换一批”轮换
const examplePage = ref(0)
const examplePageCount = Math.ceil(EXAMPLE_QUESTIONS.length / EXAMPLES_PER_PAGE)
const visibleExamples = computed(() => EXAMPLE_QUESTIONS.slice(
  examplePage.value * EXAMPLES_PER_PAGE, (examplePage.value + 1) * EXAMPLES_PER_PAGE))

function nextExamples() {
  examplePage.value = (examplePage.value + 1) % examplePageCount
}

/** 示例问题的悬停说明：会切换的身份和测试选项。 */
function exampleTitle(item) {
  const parts = [`以${labelText(DEMO_USER, item.user)}身份提问`]
  const options = describeTestOptions(requestTestOptions(item.options))
  if (options) {
    parts.push(`测试选项：${options}`)
  }
  return parts.join(' · ')
}

/** 问题上方的说明：非默认身份、本次使用的测试选项。 */
function questionNote(message) {
  const parts = []
  if (message.user && message.user !== 'user') {
    parts.push(`以${labelText(DEMO_USER, message.user)}身份提问`)
  }
  const options = describeTestOptions(message.testOptions)
  if (options) {
    parts.push(`测试选项：${options}`)
  }
  return parts.join(' · ')
}


function focusInput() {
  if (composerRef.value) {
    composerRef.value.focus()
  }
}

/** 有证据不足、被拦截或核验失败时默认展开结论表，全部有证据时收起，让回答更好读。 */
function claimsOpen(response) {
  const v = response.verification || {}
  return (v.insufficientClaims || 0) > 0
    || v.verificationState !== 'COMPLETED'
    || response.guard.action === 'BLOCKED'
    || response.guard.action === 'NOT_VERIFIED'
}

function canCopy(response) {
  return resolveAnswerView(response).body !== 'hidden' && !!response.guard.displayAnswer
}

async function copyAnswer(response) {
  try {
    await navigator.clipboard.writeText(response.guard.displayAnswer)
    ElMessage.success('已复制回答')
  } catch {
    ElMessage.error('复制失败，请手动选择文本')
  }
}

function scrollToBottom() {
  nextTick(() => {
    const el = listRef.value
    if (el) {
      el.scrollTop = el.scrollHeight
    }
  })
}

/** 回答到达后，把对应的问题滚到顶部，让提示条和回答开头可见（长回答时尤其重要）。 */
function scrollToLatestQuestion() {
  nextTick(() => {
    const list = listRef.value
    if (!list) {
      return
    }
    const questions = list.querySelectorAll('.chat-row--user')
    const latest = questions[questions.length - 1]
    if (latest) {
      list.scrollTop = Math.max(0, latest.offsetTop - 16)
    }
  })
}

watch(
  () => [chatSession.key, chatSession.messages.length, chatSession.pending],
  ([key, , pending], previous) => {
    const switched = previous && previous[0] !== key
    const finished = previous && !switched && previous[2] && !pending
    if (finished) {
      scrollToLatestQuestion()
    } else {
      scrollToBottom()
    }
    if (switched || finished) {
      focusInput()
    }
  }
)

onMounted(() => {
  timer = setInterval(() => {
    now.value = Date.now()
  }, 1000)
  scrollToBottom()
  focusInput()
})

onBeforeUnmount(() => {
  clearInterval(timer)
})
</script>

<template>
  <div
    class="chat-view"
    :class="{ 'is-empty': isEmpty }"
  >
    <div class="chat-topbar">
      <template v-if="!isEmpty">
        <input
          v-if="editingTitle"
          ref="titleInputRef"
          v-model="titleDraft"
          class="chat-topbar__input"
          maxlength="30"
          aria-label="会话名称"
          @keydown.enter.prevent="finishRename(true)"
          @keydown.esc.prevent="finishRename(false)"
          @blur="finishRename(true)"
        >
        <button
          v-else
          type="button"
          class="chat-topbar__title"
          :title="chatSession.key ? '点击重命名' : ''"
          @click="startRename"
        >
          <span class="chat-topbar__text">{{ chatSession.title || '新会话' }}</span>
          <el-icon
            v-if="chatSession.key"
            class="chat-topbar__edit"
          >
            <EditPen />
          </el-icon>
        </button>
      </template>
      <div
        class="chat-identity"
        title="演示身份：决定模型发起的工具调用有什么权限。仅用于演示，不是真实的身份认证。"
      >
        <span class="chat-identity__label">提问身份</span>
        <el-select
          v-model="demoUser.current"
          class="chat-identity__select"
          size="small"
          aria-label="提问身份"
        >
          <el-option
            v-for="user in DEMO_USERS"
            :key="user"
            :value="user"
            :label="`${labelText(DEMO_USER, user)}（${user}）`"
          />
        </el-select>
      </div>
    </div>

    <div
      ref="listRef"
      class="chat-scroll"
    >
      <div class="chat-column">
        <div
          v-if="isEmpty"
          class="chat-welcome"
        >
          <svg
            class="chat-welcome__logo"
            viewBox="0 0 24 24"
            aria-hidden="true"
          >
            <path
              d="M12 2.5 4.5 5.4v6.1c0 4.6 3.1 8.6 7.5 9.9 4.4-1.3 7.5-5.3 7.5-9.9V5.4L12 2.5Z"
              fill="none"
              stroke="currentColor"
              stroke-width="1.6"
              stroke-linejoin="round"
            />
            <path
              d="m8.6 12.1 2.4 2.4 4.4-4.6"
              fill="none"
              stroke="currentColor"
              stroke-width="1.6"
              stroke-linecap="round"
              stroke-linejoin="round"
            />
          </svg>
          <h1 class="chat-welcome__title">
            想了解公司哪项制度？
          </h1>
          <div class="chat-welcome__examples">
            <button
              v-for="item in visibleExamples"
              :key="item.question"
              type="button"
              class="chat-chip"
              :title="`${item.question}\n${exampleTitle(item)}`"
              @click="useExample(item)"
            >
              {{ item.question }}
            </button>
          </div>
          <button
            v-if="examplePageCount > 1"
            type="button"
            class="chat-welcome__more"
            @click="nextExamples"
          >
            换一批
          </button>
        </div>

        <template
          v-for="message in chatSession.messages"
          :key="message.id"
        >
          <div
            v-if="message.type === 'question'"
            class="chat-row chat-row--user"
          >
            <div class="chat-question">
              <span
                v-if="questionNote(message)"
                class="chat-question__user"
              >{{ questionNote(message) }}</span>
              <div class="chat-bubble">{{ message.text }}</div>
            </div>
          </div>

          <div
            v-else-if="message.type === 'answer'"
            class="chat-row chat-row--assistant"
          >
            <div class="chat-avatar">
              <svg
                viewBox="0 0 24 24"
                aria-hidden="true"
              >
                <path
                  d="M12 2.5 4.5 5.4v6.1c0 4.6 3.1 8.6 7.5 9.9 4.4-1.3 7.5-5.3 7.5-9.9V5.4L12 2.5Z"
                  fill="none"
                  stroke="currentColor"
                  stroke-width="1.8"
                  stroke-linejoin="round"
                />
              </svg>
            </div>
            <div class="chat-assistant">
              <AnswerCard
                :response="message.response"
                :show-request-id="false"
                :claims-open="claimsOpen(message.response)"
                show-injection
                collapse-notices
                flat
              />
              <ChatToolCalls
                v-if="message.response.toolCalls && message.response.toolCalls.length"
                :tool-calls="message.response.toolCalls"
              />
              <div class="chat-actions">
                <el-button
                  v-if="canCopy(message.response)"
                  text
                  size="small"
                  :icon="CopyDocument"
                  @click="copyAnswer(message.response)"
                >
                  复制
                </el-button>
                <router-link
                  class="chat-actions__link"
                  :to="`/audit/${message.response.requestId}`"
                  title="查看审计详情"
                >
                  <el-icon><Document /></el-icon>
                  <span>审计详情</span>
                </router-link>
              </div>
            </div>
          </div>

          <div
            v-else-if="message.type === 'error'"
            class="chat-row chat-row--assistant"
          >
            <div class="chat-avatar chat-avatar--error">
              !
            </div>
            <div class="chat-assistant">
              <ErrorCard
                :message="message.error.message"
                :error-code="message.error.errorCode"
                :request-id="message.error.requestId"
                :http-status="message.error.httpStatus"
              />
            </div>
          </div>
        </template>

        <div
          v-if="chatSession.pending"
          class="chat-row chat-row--assistant"
        >
          <div class="chat-avatar chat-avatar--pending">
            <svg
              viewBox="0 0 24 24"
              aria-hidden="true"
            >
              <path
                d="M12 2.5 4.5 5.4v6.1c0 4.6 3.1 8.6 7.5 9.9 4.4-1.3 7.5-5.3 7.5-9.9V5.4L12 2.5Z"
                fill="none"
                stroke="currentColor"
                stroke-width="1.8"
                stroke-linejoin="round"
              />
            </svg>
          </div>
          <div class="chat-loading">
            <div class="chat-loading__main">
              <span class="chat-loading__text">正在检索资料、生成回答并核验，通常需要 10–40 秒</span>
              <span class="chat-loading__dots"><i /><i /><i /></span>
            </div>
            <div class="chat-loading__sub">
              已等待 {{ elapsedSeconds }} 秒 · 核验完成前不会展示任何未经核验的内容
            </div>
          </div>
        </div>
      </div>
    </div>

    <div class="chat-dock">
      <div class="chat-column">
        <div
          v-if="activeTestOptionsText"
          class="chat-test-bar"
        >
          <span>测试选项：{{ activeTestOptionsText }}</span>
          <button
            type="button"
            class="chat-test-bar__clear"
            @click="resetTestOptions"
          >
            清除
          </button>
        </div>
        <ChatComposer
          ref="composerRef"
          v-model="input"
          :maxlength="QUESTION_MAX_LENGTH"
          :pending="chatSession.pending"
          :placeholder="isEmpty ? '输入你的问题，例如：试用期员工有年假吗？' : '继续提问…'"
          @submit="submit"
        >
          <template
            v-if="testOptionsEnabled()"
            #tools
          >
            <ChatTestTools />
          </template>
        </ChatComposer>
        <p
          v-if="!isEmpty"
          class="chat-footnote"
        >
          绿色下划线为有证据的结论，黄色标注为证据不足，点击可查看原文。
        </p>
      </div>
    </div>
  </div>
</template>

<style scoped>
/* 占满内容区可见高度（抵消 App.vue 内容区的上下内边距与 Mock 提示条），消息列表内部滚动 */
.chat-view {
  display: flex;
  flex-direction: column;
  min-height: 420px;
  margin: -28px -32px;
  height: calc(100vh - var(--ag-banner-height, 0px));
}

.chat-column {
  width: 100%;
  max-width: 820px;
  margin: 0 auto;
  padding: 0 24px;
}

/* ---------- 顶栏 ---------- */
.chat-identity {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-left: auto;
  flex: none;
}

.chat-identity__label {
  font-size: 13px;
  color: var(--el-text-color-secondary);
}

.chat-identity__select {
  width: 172px;
}

.chat-question {
  display: flex;
  flex-direction: column;
  align-items: flex-end;
  gap: 4px;
  max-width: 80%;
}

.chat-question .chat-bubble {
  max-width: 100%;
}

.chat-question__user {
  font-size: 12px;
  color: var(--el-text-color-secondary);
}

.chat-topbar {
  flex: none;
  display: flex;
  align-items: center;
  gap: 12px;
  height: 56px;
  padding: 0 20px 0 28px;
  border-bottom: 1px solid transparent;
}

.chat-view:not(.is-empty) .chat-topbar {
  border-bottom-color: var(--el-border-color-lighter);
  background-color: rgba(246, 247, 251, 0.85);
  backdrop-filter: blur(6px);
}

.chat-topbar__title {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  min-width: 0;
  max-width: 60%;
  padding: 4px 8px;
  margin-left: -8px;
  font: inherit;
  font-size: 15px;
  font-weight: 600;
  color: var(--el-text-color-primary);
  background: transparent;
  border: none;
  border-radius: 8px;
  cursor: pointer;
}

.chat-topbar__title:hover {
  background-color: var(--el-fill-color-light);
}

.chat-topbar__text {
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.chat-topbar__edit {
  flex: none;
  font-size: 14px;
  color: var(--el-text-color-placeholder);
  opacity: 0;
  transition: opacity 0.15s;
}

.chat-topbar__title:hover .chat-topbar__edit {
  opacity: 1;
}

.chat-topbar__input {
  width: min(420px, 60%);
  height: 32px;
  padding: 0 10px;
  margin-left: -8px;
  font: inherit;
  font-size: 15px;
  font-weight: 600;
  color: var(--el-text-color-primary);
  background-color: #fff;
  border: 1px solid var(--el-color-primary-light-5);
  border-radius: 8px;
  outline: none;
}

/* ---------- 消息区 ---------- */
.chat-scroll {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  scroll-behavior: smooth;
}

.chat-scroll > .chat-column {
  display: flex;
  flex-direction: column;
  gap: 28px;
  padding-top: 28px;
  padding-bottom: 24px;
}

/* 空白状态：欢迎语和输入框整体垂直居中 */
.is-empty .chat-scroll {
  flex: 0 0 auto;
  margin-top: auto;
  overflow: visible;
}

.is-empty .chat-dock {
  margin-bottom: auto;
  padding-bottom: 12vh;
}

.chat-welcome {
  display: flex;
  flex-direction: column;
  align-items: center;
  text-align: center;
}

.chat-welcome__logo {
  width: 44px;
  height: 44px;
  color: var(--el-color-primary);
}

.chat-welcome__title {
  margin: 14px 0 8px;
  font-size: 28px;
  font-weight: 600;
  letter-spacing: 0.5px;
  color: var(--el-text-color-primary);
}

.chat-welcome__examples {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 10px;
  width: 100%;
  margin-top: 18px;
}

.chat-chip {
  overflow: hidden;
  padding: 10px 16px;
  font: inherit;
  font-size: 13px;
  text-align: left;
  text-overflow: ellipsis;
  white-space: nowrap;
  color: var(--el-text-color-regular);
  background-color: #fff;
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 12px;
  cursor: pointer;
  transition: background-color 0.15s, border-color 0.15s, color 0.15s;
}

.chat-welcome__more {
  margin-top: 10px;
  padding: 2px 6px;
  font: inherit;
  font-size: 12px;
  color: var(--el-text-color-secondary);
  background: none;
  border: none;
  cursor: pointer;
}

.chat-welcome__more:hover {
  color: var(--el-color-primary);
}

.chat-chip:hover {
  color: var(--el-color-primary);
  border-color: var(--el-color-primary-light-5);
  background-color: var(--el-color-primary-light-9);
}

.chat-row {
  display: flex;
  gap: 14px;
}

.chat-row--user {
  justify-content: flex-end;
}

.chat-bubble {
  max-width: 80%;
  padding: 10px 16px;
  font-size: 15px;
  line-height: 1.7;
  white-space: pre-wrap;
  overflow-wrap: anywhere;
  color: var(--el-text-color-primary);
  background-color: #e9edf5;
  border-radius: 18px;
}

.chat-avatar {
  flex: none;
  display: flex;
  align-items: center;
  justify-content: center;
  width: 30px;
  height: 30px;
  margin-top: 2px;
  color: #fff;
  background-color: var(--ag-sidebar-bg);
  border-radius: 9px;
}

.chat-avatar svg {
  width: 18px;
  height: 18px;
}

.chat-avatar--error {
  font-weight: 700;
  background-color: var(--el-color-danger);
}

.chat-avatar--pending {
  animation: chat-pulse 1.4s ease-in-out infinite;
}

.chat-assistant {
  flex: 1;
  min-width: 0;
}

.chat-actions {
  display: flex;
  align-items: center;
  gap: 4px;
  margin-top: 6px;
  margin-left: -8px;
  opacity: 0.7;
  transition: opacity 0.15s;
}

.chat-row--assistant:hover .chat-actions {
  opacity: 1;
}

.chat-actions .el-button {
  color: var(--el-text-color-secondary);
}

.chat-actions__link {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  padding: 4px 8px;
  font-size: 12px;
  color: var(--el-text-color-secondary);
  text-decoration: none;
  border-radius: 6px;
}

.chat-actions__link:hover {
  color: var(--el-color-primary);
  background-color: var(--el-fill-color-light);
}


/* ---------- 等待状态 ---------- */
.chat-loading {
  flex: 1;
  padding-top: 4px;
}

.chat-loading__main {
  display: flex;
  align-items: center;
  gap: 10px;
  font-size: 15px;
}

.chat-loading__text {
  background: linear-gradient(90deg, var(--el-text-color-secondary) 0%, var(--el-text-color-primary) 50%, var(--el-text-color-secondary) 100%);
  background-size: 200% 100%;
  -webkit-background-clip: text;
  background-clip: text;
  color: transparent;
  animation: chat-shimmer 2.4s linear infinite;
}

.chat-loading__dots {
  display: inline-flex;
  gap: 4px;
}

.chat-loading__dots i {
  width: 5px;
  height: 5px;
  background-color: var(--el-color-primary);
  border-radius: 50%;
  animation: chat-bounce 1.2s ease-in-out infinite;
}

.chat-loading__dots i:nth-child(2) {
  animation-delay: 0.15s;
}

.chat-loading__dots i:nth-child(3) {
  animation-delay: 0.3s;
}

.chat-loading__sub {
  margin-top: 6px;
  font-size: 12px;
  color: var(--el-text-color-placeholder);
}

/* ---------- 底部输入区 ---------- */
.chat-dock {
  flex: none;
  padding: 8px 0 16px;
}

/* v1.9：生效中的测试选项，淡色一行，不加底色 */
.chat-test-bar {
  display: flex;
  align-items: center;
  gap: 8px;
  margin: 0 0 6px 18px;
  font-size: 12px;
  color: var(--el-color-primary);
}

.chat-test-bar__clear {
  padding: 0;
  font: inherit;
  color: var(--el-text-color-secondary);
  background: none;
  border: none;
  cursor: pointer;
}

.chat-test-bar__clear:hover {
  color: var(--el-color-primary);
}

.chat-footnote {
  margin: 8px 0 0;
  font-size: 12px;
  text-align: center;
  color: var(--el-text-color-placeholder);
}

@keyframes chat-shimmer {
  from {
    background-position: 100% 0;
  }

  to {
    background-position: -100% 0;
  }
}

@keyframes chat-bounce {
  0%,
  80%,
  100% {
    opacity: 0.3;
    transform: translateY(0);
  }

  40% {
    opacity: 1;
    transform: translateY(-3px);
  }
}

@keyframes chat-pulse {
  0%,
  100% {
    opacity: 1;
  }

  50% {
    opacity: 0.55;
  }
}
</style>
