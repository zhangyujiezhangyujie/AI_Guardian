<script setup>
import { computed, ref } from 'vue'
import { ArrowRight } from '@element-plus/icons-vue'

import InjectionNotice from './InjectionNotice.vue'
import ConflictPanel from './ConflictPanel.vue'

/**
 * 问答页回答下方的提示列表：把“疑似提示词注入”“资料之间存在不一致”等提示收进一个可展开的列表。
 * 默认收起，只显示一个小箭头和各提示的颜色圆点；展开后每项一行（圆点 + 一句话），点某一项展开详细内容。
 */
const props = defineProps({
  injection: {
    type: Object,
    default: null
  },
  conflicts: {
    type: Array,
    default: () => []
  }
})

const emit = defineEmits(['open-evidence'])

const items = computed(() => {
  const list = []
  const injection = props.injection
  if (injection?.detected) {
    const count = (injection.quarantinedEvidenceIds || []).length
    let summary = '检测到疑似提示词注入'
    if (count > 0) {
      summary = `有 ${count} 个资料片段疑似提示词注入，已隔离`
    } else if (injection.questionFlagged) {
      summary = '问题本身疑似提示词注入'
    }
    list.push({ key: 'injection', kind: 'danger', summary })
  }
  props.conflicts.forEach((conflict, index) => {
    list.push({
      key: `conflict-${index}`,
      kind: 'warning',
      summary: `资料说法不一致：${conflict.topic}`,
      conflict
    })
  })
  return list
})

const open = ref(false)
const active = ref(null)

function toggleItem(key) {
  active.value = active.value === key ? null : key
}
</script>

<template>
  <div
    v-if="items.length"
    class="answer-notices"
    :class="{ 'answer-notices--open': open }"
  >
    <button
      type="button"
      class="answer-notices__toggle"
      :aria-expanded="open"
      @click="open = !open"
    >
      <el-icon class="answer-notices__arrow">
        <ArrowRight />
      </el-icon>
      <span class="answer-notices__label">{{ items.length }} 条提示</span>
      <span
        v-if="!open"
        class="answer-notices__dots"
      >
        <span
          v-for="item in items"
          :key="item.key"
          class="answer-notices__dot"
          :class="`answer-notices__dot--${item.kind}`"
        />
      </span>
    </button>

    <ul
      v-if="open"
      class="answer-notices__list"
    >
      <li
        v-for="item in items"
        :key="item.key"
        class="answer-notices__item"
        :class="{ 'answer-notices__item--active': active === item.key }"
      >
        <button
          type="button"
          class="answer-notices__row"
          :aria-expanded="active === item.key"
          @click="toggleItem(item.key)"
        >
          <span
            class="answer-notices__dot"
            :class="`answer-notices__dot--${item.kind}`"
          />
          <span class="answer-notices__summary">{{ item.summary }}</span>
          <el-icon class="answer-notices__chevron">
            <ArrowRight />
          </el-icon>
        </button>
        <div
          v-if="active === item.key"
          class="answer-notices__detail"
        >
          <InjectionNotice
            v-if="item.key === 'injection'"
            :injection="injection"
            bare
            @open-evidence="emit('open-evidence', $event)"
          />
          <ConflictPanel
            v-else
            :conflicts="[item.conflict]"
            bare
            @open-evidence="emit('open-evidence', $event)"
          />
        </div>
      </li>
    </ul>
  </div>
</template>

<style scoped>
.answer-notices {
  font-size: 13px;
  color: var(--el-text-color-secondary);
}

.answer-notices__toggle {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 2px 6px 2px 0;
  border: none;
  background: none;
  font: inherit;
  color: var(--el-text-color-secondary);
  cursor: pointer;
}

.answer-notices__toggle:hover {
  color: var(--el-text-color-regular);
}

.answer-notices__arrow,
.answer-notices__chevron {
  font-size: 12px;
  transition: transform 0.15s ease;
}

.answer-notices--open .answer-notices__arrow {
  transform: rotate(90deg);
}

.answer-notices__dots {
  display: inline-flex;
  gap: 4px;
  margin-left: 2px;
}

.answer-notices__dot {
  flex: none;
  width: 6px;
  height: 6px;
  border-radius: 50%;
}

.answer-notices__dot--danger {
  background-color: var(--el-color-danger-light-3);
}

.answer-notices__dot--warning {
  background-color: var(--el-color-warning-light-3);
}

.answer-notices__list {
  margin: 2px 0 0;
  padding: 0 0 0 18px;
  list-style: none;
}

.answer-notices__row {
  display: flex;
  align-items: center;
  gap: 8px;
  width: 100%;
  padding: 4px 0;
  border: none;
  background: none;
  font: inherit;
  text-align: left;
  color: var(--el-text-color-secondary);
  cursor: pointer;
}

.answer-notices__row:hover,
.answer-notices__item--active .answer-notices__row {
  color: var(--el-text-color-regular);
}

.answer-notices__summary {
  min-width: 0;
}

.answer-notices__chevron {
  color: var(--el-text-color-placeholder);
}

.answer-notices__item--active .answer-notices__chevron {
  transform: rotate(90deg);
}

.answer-notices__detail {
  margin: 2px 0 8px 3px;
  padding: 0 0 0 11px;
  border-left: 1px solid var(--el-border-color);
}

.answer-notices__detail :deep(.injection-notice),
.answer-notices__detail :deep(.conflict-panel) {
  font-size: 13px;
  color: var(--el-text-color-secondary);
}

.answer-notices__detail :deep(.injection-notice__id),
.answer-notices__detail :deep(.conflict-panel__source) {
  color: var(--el-color-primary-light-3);
}

.answer-notices__detail :deep(.conflict-panel__sides) {
  color: var(--el-text-color-secondary);
}
</style>
