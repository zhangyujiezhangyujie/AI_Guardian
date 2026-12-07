<script setup>
import { computed } from 'vue'

/**
 * 问答页的注入提示（契约 v1.6 response.injection，v1.8 起在问答页展示）：
 * 有片段被隔离时，说明这些片段没有用于回答，可点开查看原文；问题本身疑似注入时显示后端给出的说明。
 */
const props = defineProps({
  injection: {
    type: Object,
    default: null
  },
  // 收进提示列表时只显示内容，不要标题和外框
  bare: {
    type: Boolean,
    default: false
  }
})

const emit = defineEmits(['open-evidence'])

const quarantined = computed(() => props.injection?.quarantinedEvidenceIds || [])

const visible = computed(() => Boolean(props.injection?.detected))
</script>

<template>
  <div
    v-if="visible"
    class="injection-notice"
    :class="{ 'injection-notice--bare': bare }"
  >
    <div
      v-if="!bare"
      class="injection-notice__title"
    >
      检测到疑似提示词注入
    </div>
    <div class="injection-notice__text">
      {{ injection.message }}
    </div>
    <div
      v-if="quarantined.length"
      class="injection-notice__ids"
    >
      被隔离的片段：
      <button
        v-for="id in quarantined"
        :key="id"
        type="button"
        class="injection-notice__id"
        :title="`查看原文 ${id}`"
        @click="emit('open-evidence', { evidenceId: id, quote: null })"
      >
        {{ id }}
      </button>
      <span class="injection-notice__hint">其中的内容（包括里面写的规定）都没有用于回答。</span>
    </div>
  </div>
</template>

<style scoped>
.injection-notice {
  padding: 10px 16px;
  border: 1px solid var(--el-color-danger-light-7);
  border-radius: 12px;
  background-color: var(--el-color-danger-light-9);
  font-size: 14px;
  line-height: 1.7;
  color: var(--el-text-color-regular);
}

.injection-notice--bare {
  padding: 0;
  border: none;
  background: none;
}

.injection-notice__title {
  font-weight: 600;
  color: var(--el-color-danger);
}

.injection-notice__id {
  margin-right: 8px;
  padding: 0;
  border: none;
  background: none;
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
  font-size: 13px;
  color: var(--el-color-primary);
  cursor: pointer;
}

.injection-notice__id:hover {
  text-decoration: underline;
}

.injection-notice__hint {
  color: var(--el-text-color-secondary);
}
</style>
