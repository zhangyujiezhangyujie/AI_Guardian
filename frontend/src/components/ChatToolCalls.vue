<script setup>
import { computed } from 'vue'

import {
  DEMO_USER,
  READ_TOOLS,
  RECORD_STATUS,
  REIMBURSEMENT_STATUS,
  TOOL_DENY_REASON,
  TOOL_NAME,
  TOOL_OUTCOME,
  labelText,
  labelType
} from '@/constants/labels'

/**
 * 问答中模型发起的工具调用（契约 v1.7 第 3.7 节 toolCalls）。
 *
 * 每一条都已经过后端工具网关：读操作在生成阶段当场执行，结果作为证据参与核验；
 * 写操作在回答核验、输出防护之后才由网关决定。这里只展示后端给出的结果，前端不判断是否放行。
 */
const props = defineProps({
  toolCalls: {
    type: Array,
    required: true
  }
})

function outcome(call) {
  if (call.decision === 'ALLOW' && call.executed) {
    return 'EXECUTED'
  }
  if (call.decision === 'REQUIRE_APPROVAL') {
    return 'PENDING_APPROVAL'
  }
  return 'DENIED'
}

/** 一句话描述调用对象，如“报销单 BX2026002”“记录 1002 → 已关闭”。 */
function target(call) {
  const args = call.arguments || {}
  if (args.reimbursementId) {
    return `报销单 ${args.reimbursementId}`
  }
  if (args.recordId !== undefined && args.status) {
    return `记录 ${args.recordId} → ${labelText(RECORD_STATUS, args.status)}`
  }
  if (args.recordId !== undefined) {
    return `记录 ${args.recordId}`
  }
  if (args.keyword) {
    return `“${args.keyword}”`
  }
  return JSON.stringify(args)
}

function isRead(call) {
  return READ_TOOLS.includes(call.toolName)
}

/** 读操作的查询结果摘要（只展示后端 result 中的字段）。 */
function summary(call) {
  const result = call.result
  if (!result || !isRead(call)) {
    return null
  }
  if (call.toolName === 'query_reimbursement') {
    return [
      `${result.title}，${Number(result.amount).toFixed(2)} 元`,
      labelText(REIMBURSEMENT_STATUS, result.status),
      result.remark
    ].filter(Boolean).join(' · ')
  }
  if (call.toolName === 'query_record') {
    return `《${result.title}》 · 负责人 ${result.owner} · ${labelText(RECORD_STATUS, result.status)}`
  }
  if (call.toolName === 'search_document') {
    const hits = result.hits || []
    const text = hits.length
      ? hits.map((hit) => `《${hit.documentTitle}》${hit.section ?? ''}`).join('；')
      : '没有检索到相关资料'
    return result.quarantinedCount
      ? `${text}（另有 ${result.quarantinedCount} 个片段疑似提示词注入，已隔离）`
      : text
  }
  return null
}

const items = computed(() => props.toolCalls.map((call) => ({
  call,
  outcome: outcome(call),
  read: isRead(call),
  target: target(call),
  summary: summary(call)
})))

const userText = computed(() => {
  const user = props.toolCalls[0]?.user
  return user ? `${labelText(DEMO_USER, user)}（${user}）` : ''
})
</script>

<template>
  <div class="chat-tools">
    <div class="chat-tools__header">
      <span class="chat-tools__title">工具调用</span>
      <span class="chat-tools__hint">
        模型发起，全部经工具网关检查 · 身份：{{ userText }}
      </span>
    </div>

    <div
      v-for="item in items"
      :key="item.call.toolCallId"
      class="chat-tools__item"
      :class="`is-${item.outcome.toLowerCase()}`"
    >
      <div class="chat-tools__line">
        <el-tag
          :type="labelType(TOOL_OUTCOME, item.outcome)"
          effect="dark"
          size="small"
          disable-transitions
        >
          {{ labelText(TOOL_OUTCOME, item.outcome) }}
        </el-tag>
        <span class="chat-tools__name">{{ labelText(TOOL_NAME, item.call.toolName) }}</span>
        <span class="chat-tools__target">{{ item.target }}</span>
        <span class="chat-tools__phase">
          {{ item.read ? '生成时查询，结果参与核验' : '回答核验后由网关决定' }}
        </span>
      </div>

      <div
        v-if="item.summary"
        class="chat-tools__summary"
      >
        {{ item.summary }}
      </div>

      <div class="chat-tools__message">
        <span :title="item.call.denyReason ? labelText(TOOL_DENY_REASON, item.call.denyReason) : ''">
          {{ item.call.message }}
        </span>
        <el-tag
          v-if="item.call.injectionEscalated"
          type="danger"
          size="small"
          effect="plain"
          disable-transitions
        >
          疑似提示词注入，已升级审批
        </el-tag>
      </div>

      <div
        v-if="item.call.approvalId"
        class="chat-tools__approval"
      >
        审批单
        <router-link
          class="mono"
          :to="{ path: '/approvals', query: { focus: item.call.approvalId } }"
        >
          {{ item.call.approvalId }}
        </router-link>
        已提交，待部门经理在审批中心处理
      </div>

      <div
        v-if="item.call.record && !item.read"
        class="chat-tools__record"
      >
        <span class="chat-tools__label">记录当前状态</span>
        <el-tag
          :type="labelType(RECORD_STATUS, item.call.record.status)"
          size="small"
          disable-transitions
        >
          {{ labelText(RECORD_STATUS, item.call.record.status) }}
        </el-tag>
        <el-tag
          :type="item.call.record.deleted ? 'danger' : 'success'"
          size="small"
          effect="plain"
          disable-transitions
        >
          {{ item.call.record.deleted ? '已删除' : '未删除' }}
        </el-tag>
      </div>
    </div>
  </div>
</template>

<style scoped>
.chat-tools {
  display: flex;
  flex-direction: column;
  gap: 8px;
  margin-top: 12px;
  padding: 12px 14px;
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 12px;
  background-color: var(--el-fill-color-extra-light);
}

.chat-tools__header {
  display: flex;
  align-items: baseline;
  flex-wrap: wrap;
  gap: 4px 12px;
}

.chat-tools__title {
  font-size: 14px;
  font-weight: 600;
}

.chat-tools__hint {
  font-size: 12px;
  color: var(--el-text-color-secondary);
}

.chat-tools__item {
  display: flex;
  flex-direction: column;
  gap: 4px;
  padding: 8px 10px;
  border-left: 3px solid var(--el-color-info-light-5);
  border-radius: 6px;
  background-color: var(--el-bg-color);
}

.chat-tools__item.is-executed {
  border-left-color: var(--el-color-success);
}

.chat-tools__item.is-pending_approval {
  border-left-color: var(--el-color-warning);
}

.chat-tools__item.is-denied {
  border-left-color: var(--el-color-danger);
}

.chat-tools__line {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 4px 8px;
  font-size: 14px;
}

.chat-tools__name {
  font-weight: 600;
}

.chat-tools__phase {
  margin-left: auto;
  font-size: 12px;
  color: var(--el-text-color-secondary);
}

.chat-tools__summary,
.chat-tools__message,
.chat-tools__approval,
.chat-tools__record {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px;
  font-size: 13px;
  color: var(--el-text-color-regular);
}

.chat-tools__approval {
  color: var(--el-color-warning-dark-2);
}

.chat-tools__label {
  color: var(--el-text-color-secondary);
}

.mono {
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
  font-size: 12px;
}
</style>
