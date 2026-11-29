<script setup>
import { computed, nextTick, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ChatDotRound, Collection, Tickets, Monitor, Stamp, EditPen, Close } from '@element-plus/icons-vue'

import { USE_MOCK } from '@/mock'
import {
  chatStore,
  deleteConversation,
  renameConversation,
  resetChatSession,
  selectConversation
} from '@/stores/chatSession'

/**
 * 整体布局（任务卡 6.1）：左侧深色导航（品牌 + 三项导航）+ 右侧浅色内容区。
 * 标题文字保持“AI Guardian · AI 幻觉防火墙”。
 */

const route = useRoute()
const router = useRouter()

const navItems = [
  {
    path: '/chat',
    label: '问答核验',
    icon: ChatDotRound
  },
  {
    path: '/knowledge',
    label: '知识库',
    icon: Collection
  },
  {
    path: '/audit',
    label: '审计日志',
    icon: Tickets
  },
  {
    path: '/demo',
    label: '演示场景',
    icon: Monitor
  },
  {
    path: '/approvals',
    label: '审批中心',
    icon: Stamp
  }
]

// 审计详情页 /audit/:requestId 也高亮“审计日志”
const activeMenu = computed(() => {
  const matched = navItems.find((item) => route.path.startsWith(item.path))
  return matched ? matched.path : route.path
})

const onChat = computed(() => route.path.startsWith('/chat'))

function startNewChat() {
  resetChatSession()
  if (!onChat.value) {
    router.push('/chat')
  }
}

// 最近会话重命名：点铅笔或双击标题进入编辑，Enter / 失焦保存，Esc 取消
const renamingKey = ref(null)
const renameDraft = ref('')

function startRename(c) {
  renamingKey.value = c.key
  renameDraft.value = c.title
  nextTick(() => {
    const el = document.querySelector('.history-item__input')
    if (el) {
      el.focus()
      el.select()
    }
  })
}

function finishRename(save) {
  if (!renamingKey.value) {
    return
  }
  if (save) {
    renameConversation(renamingKey.value, renameDraft.value)
  }
  renamingKey.value = null
}

function openConversation(key) {
  selectConversation(key)
  if (!onChat.value) {
    router.push('/chat')
  }
}
</script>

<template>
  <div
    class="layout"
    :style="{ '--ag-banner-height': USE_MOCK ? '32px' : '0px' }"
  >
    <aside class="layout-aside">
      <div class="brand">
        <svg
          class="brand-logo"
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
          <path
            d="m8.6 12.1 2.4 2.4 4.4-4.6"
            fill="none"
            stroke="currentColor"
            stroke-width="1.8"
            stroke-linecap="round"
            stroke-linejoin="round"
          />
        </svg>
        <div class="brand-text">
          <div class="brand-name">
            AI Guardian
          </div>
          <div class="brand-sub">
            AI 幻觉防火墙
          </div>
        </div>
        <el-tooltip
          content="新会话"
          placement="right"
          :show-after="300"
        >
          <button
            type="button"
            class="new-chat"
            aria-label="新会话"
            @click="startNewChat"
          >
            <el-icon :size="18">
              <EditPen />
            </el-icon>
          </button>
        </el-tooltip>
      </div>


      <el-menu
        :default-active="activeMenu"
        router
        class="layout-menu"
      >
        <el-menu-item
          v-for="item in navItems"
          :key="item.path"
          :index="item.path"
        >
          <el-icon>
            <component :is="item.icon" />
          </el-icon>
          <span>{{ item.label }}</span>
        </el-menu-item>
      </el-menu>

      <div
        v-if="chatStore.conversations.length > 0"
        class="history"
      >
        <div class="history-title">
          最近会话
        </div>
        <div class="history-list">
          <div
            v-for="c in chatStore.conversations"
            :key="c.key"
            class="history-item"
            :class="{ 'is-active': onChat && chatStore.activeKey === c.key }"
            :title="c.title"
            @click="renamingKey !== c.key && openConversation(c.key)"
          >
            <input
              v-if="renamingKey === c.key"
              v-model="renameDraft"
              class="history-item__input"
              maxlength="30"
              aria-label="会话名称"
              @click.stop
              @keydown.enter.prevent="finishRename(true)"
              @keydown.esc.prevent="finishRename(false)"
              @blur="finishRename(true)"
            >
            <template v-else>
              <span
                class="history-item__text"
                @dblclick.stop="startRename(c)"
              >{{ c.title }}</span>
              <span
                v-if="c.pending"
                class="history-item__pending"
                title="正在核验"
              />
              <template v-else>
                <button
                  type="button"
                  class="history-item__btn history-item__rename"
                  title="重命名"
                  @click.stop="startRename(c)"
                >
                  <el-icon><EditPen /></el-icon>
                </button>
                <button
                  type="button"
                  class="history-item__btn history-item__delete"
                  title="从列表删除（不影响审计日志）"
                  @click.stop="deleteConversation(c.key)"
                >
                  <el-icon><Close /></el-icon>
                </button>
              </template>
            </template>
          </div>
        </div>
      </div>
    </aside>

    <main class="layout-main">
      <div
        v-if="USE_MOCK"
        class="mock-banner"
      >
        前端 Mock 模式：数据为前端模拟，答辩前必须改用 npm run dev
      </div>
      <div class="layout-content">
        <router-view />
      </div>
    </main>
  </div>
</template>

<style scoped>
.layout {
  display: flex;
  height: 100%;
}

.layout-aside {
  flex: none;
  min-height: 0;
  overflow: hidden;
  display: flex;
  flex-direction: column;
  width: 220px;
  padding: 20px 14px;
  background-color: var(--ag-sidebar-bg);
  color: var(--ag-sidebar-text);
}

.brand {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 4px 0 22px 8px;
}

.brand-logo {
  flex: none;
  width: 28px;
  height: 28px;
  color: #fff;
}

.brand-text {
  flex: 1;
  min-width: 0;
  white-space: nowrap;
}

.brand-name {
  font-size: 18px;
  font-weight: 700;
  color: #fff;
  letter-spacing: 0.3px;
}

.brand-sub {
  margin-top: 2px;
  font-size: 12px;
  color: var(--ag-sidebar-muted);
}

.new-chat {
  flex: none;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 32px;
  height: 32px;
  margin-left: auto;
  padding: 0;
  color: var(--ag-sidebar-muted);
  background: transparent;
  border: none;
  border-radius: 8px;
  cursor: pointer;
  transition: background-color 0.15s, color 0.15s;
}

.new-chat:hover,
.new-chat:focus-visible {
  outline: none;
  color: #fff;
  background-color: var(--ag-sidebar-hover);
}

.history {
  display: flex;
  flex-direction: column;
  flex: 1;
  min-height: 0;
  margin-top: 18px;
  padding-top: 14px;
  border-top: 1px solid rgba(255, 255, 255, 0.08);
}

.history-title {
  padding: 0 14px 8px;
  font-size: 12px;
  color: var(--ag-sidebar-muted);
}

.history-list {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
}

.history-item {
  display: flex;
  align-items: center;
  gap: 6px;
  height: 34px;
  padding: 0 6px 0 14px;
  font-size: 13px;
  color: var(--ag-sidebar-text);
  border-radius: 8px;
  cursor: pointer;
}

.history-item:hover {
  background-color: var(--ag-sidebar-hover);
}

.history-item.is-active {
  color: #fff;
  background-color: var(--ag-sidebar-active);
}

.history-item__text {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.history-item__input {
  flex: 1;
  min-width: 0;
  height: 26px;
  padding: 0 8px;
  margin-left: -8px;
  font: inherit;
  font-size: 13px;
  color: #fff;
  background-color: rgba(255, 255, 255, 0.08);
  border: 1px solid var(--el-color-primary-light-3);
  border-radius: 6px;
  outline: none;
}

.history-item__btn {
  display: none;
  align-items: center;
  justify-content: center;
  width: 22px;
  height: 22px;
  padding: 0;
  color: var(--ag-sidebar-muted);
  background: transparent;
  border: none;
  border-radius: 6px;
  cursor: pointer;
}

.history-item:hover .history-item__btn {
  display: inline-flex;
}

.history-item__btn:hover {
  color: #fff;
  background-color: rgba(255, 255, 255, 0.1);
}

.history-item__pending {
  flex: none;
  width: 8px;
  height: 8px;
  margin-right: 7px;
  background-color: var(--el-color-primary-light-3);
  border-radius: 50%;
  animation: history-pulse 1.2s ease-in-out infinite;
}

@keyframes history-pulse {
  50% {
    opacity: 0.3;
  }
}

.layout-menu {
  border-right: none;
  background-color: transparent;
}

.layout-menu .el-menu-item {
  height: 44px;
  margin-bottom: 4px;
  padding: 0 14px !important;
  border-radius: 8px;
  color: var(--ag-sidebar-text);
  font-size: 15px;
}

.layout-menu .el-menu-item .el-icon {
  color: inherit;
}

.layout-menu .el-menu-item:hover {
  background-color: var(--ag-sidebar-hover);
  color: #fff;
}

.layout-menu .el-menu-item.is-active {
  background-color: var(--ag-sidebar-active);
  color: #fff;
  font-weight: 600;
}

.layout-main {
  flex: 1;
  display: flex;
  flex-direction: column;
  min-width: 0;
  overflow-y: auto;
  background-color: var(--el-bg-color-page);
}

.mock-banner {
  flex: none;
  display: flex;
  align-items: center;
  height: var(--ag-banner-height);
  padding: 0 24px;
  font-size: 13px;
  color: var(--el-color-warning-dark-2);
  background-color: var(--el-color-warning-light-8);
  border-bottom: 1px solid var(--el-color-warning-light-7);
}

.layout-content {
  flex: 1 0 auto;
  padding: 28px 32px;
}
</style>
