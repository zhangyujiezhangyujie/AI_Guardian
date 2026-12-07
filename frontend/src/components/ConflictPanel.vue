<script setup>
/**
 * 资料冲突（契约 v1.8，verification.conflicts）：知识库中不同资料对同一事项说法不一致。
 * 每项列出各方的文档名和原文，点击可打开证据抽屉并高亮该句。只做提示，不改变结论状态。
 */
defineProps({
  conflicts: {
    type: Array,
    required: true
  },
  // 收进提示列表时只显示内容，不要标题和外框
  bare: {
    type: Boolean,
    default: false
  }
})

const emit = defineEmits(['open-evidence'])
</script>

<template>
  <div
    class="conflict-panel"
    :class="{ 'conflict-panel--bare': bare }"
  >
    <div
      v-if="!bare"
      class="conflict-panel__title"
    >
      资料之间存在不一致
    </div>
    <div
      v-for="(conflict, index) in conflicts"
      :key="index"
      class="conflict-panel__item"
    >
      <div
        v-if="!bare"
        class="conflict-panel__topic"
      >
        {{ conflict.topic }}
      </div>
      <ul class="conflict-panel__sides">
        <li
          v-for="side in conflict.items"
          :key="side.evidenceId"
        >
          <button
            type="button"
            class="conflict-panel__source"
            :title="`查看原文 ${side.evidenceId}`"
            @click="emit('open-evidence', { evidenceId: side.evidenceId, quote: side.quote })"
          >
            《{{ side.documentTitle || side.evidenceId }}》
          </button>
          <span class="conflict-panel__quote">“{{ side.quote }}”</span>
        </li>
      </ul>
    </div>
  </div>
</template>

<style scoped>
.conflict-panel {
  padding: 12px 16px;
  border: 1px solid var(--el-color-warning-light-5);
  border-radius: 12px;
  background-color: var(--el-color-warning-light-9);
  font-size: 14px;
  line-height: 1.7;
}

.conflict-panel--bare {
  padding: 0;
  border: none;
  background: none;
}

.conflict-panel__title {
  font-weight: 600;
  color: var(--el-color-warning-dark-2);
  margin-bottom: 4px;
}

.conflict-panel__item + .conflict-panel__item {
  margin-top: 8px;
}

.conflict-panel__topic {
  color: var(--el-text-color-primary);
  font-weight: 500;
}

.conflict-panel__sides {
  margin: 2px 0 0;
  padding-left: 18px;
  color: var(--el-text-color-regular);
}

.conflict-panel__source {
  padding: 0;
  border: none;
  background: none;
  font: inherit;
  color: var(--el-color-primary);
  cursor: pointer;
}

.conflict-panel__source:hover {
  text-decoration: underline;
}
</style>
