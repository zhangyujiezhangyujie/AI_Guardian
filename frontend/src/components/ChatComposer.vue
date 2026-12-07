<script setup>
import { computed, nextTick, ref } from 'vue'

/**
 * 问答输入框：圆角卡片，文本框自动增高，右下角圆形发送按钮。
 * Enter 发送、Shift+Enter 换行；中文输入法组字时按 Enter 不发送。
 */
const props = defineProps({
  modelValue: {
    type: String,
    default: ''
  },
  maxlength: {
    type: Number,
    required: true
  },
  pending: {
    type: Boolean,
    default: false
  },
  placeholder: {
    type: String,
    default: '向制度知识库提问…'
  }
})

const emit = defineEmits(['update:modelValue', 'submit'])

const inputRef = ref(null)

const value = computed({
  get: () => props.modelValue,
  set: (v) => emit('update:modelValue', v)
})

const length = computed(() => props.modelValue.length)

const canSend = computed(() => {
  const text = props.modelValue.trim()
  return !props.pending && text.length > 0 && text.length <= props.maxlength
})

// 接近上限时才显示字数，平时保持界面干净
const showCount = computed(() => length.value >= props.maxlength * 0.8)

function submit() {
  if (canSend.value) {
    emit('submit')
  }
}

function onKeydown(event) {
  if (event.key !== 'Enter' || event.shiftKey) {
    return
  }
  if (event.isComposing || event.keyCode === 229) {
    return
  }
  event.preventDefault()
  submit()
}

function focus() {
  nextTick(() => {
    if (inputRef.value) {
      inputRef.value.focus()
    }
  })
}

function focusBox(event) {
  // 点击卡片空白处也聚焦输入框
  if (event.target === event.currentTarget) {
    focus()
  }
}

defineExpose({ focus })
</script>

<template>
  <div
    class="chat-input"
    :class="{ 'is-pending': pending }"
    @click="focusBox"
  >
    <el-input
      ref="inputRef"
      v-model="value"
      type="textarea"
      :autosize="{ minRows: 1, maxRows: 8 }"
      :maxlength="maxlength"
      resize="none"
      :placeholder="placeholder"
      @keydown="onKeydown"
    />
    <div
      class="chat-input__bar"
      @click="focusBox"
    >
      <div class="chat-input__tools">
        <slot name="tools" />
        <span class="chat-input__hint">Enter 发送 · Shift+Enter 换行</span>
      </div>
      <div class="chat-input__actions">
        <span
          v-if="showCount"
          class="chat-input__count"
          :class="{ 'is-full': length >= maxlength }"
        >{{ length }} / {{ maxlength }}</span>
        <button
          type="button"
          class="chat-send"
          :class="{ 'is-pending': pending }"
          :disabled="!canSend"
          :aria-label="pending ? '正在核验' : '发送'"
          :title="pending ? '正在核验，请稍候' : '发送'"
          @click="submit"
        >
          <span
            v-if="pending"
            class="chat-send__spinner"
          />
          <svg
            v-else
            viewBox="0 0 24 24"
            aria-hidden="true"
          >
            <path
              d="M12 19V5M5.5 11.5 12 5l6.5 6.5"
              fill="none"
              stroke="currentColor"
              stroke-width="2.2"
              stroke-linecap="round"
              stroke-linejoin="round"
            />
          </svg>
        </button>
      </div>
    </div>
  </div>
</template>

<style scoped>
.chat-input {
  display: flex;
  flex-direction: column;
  gap: 4px;
  padding: 14px 14px 10px 18px;
  background-color: #fff;
  border: 1px solid var(--el-border-color);
  border-radius: 22px;
  box-shadow: 0 1px 2px rgba(17, 24, 39, 0.04), 0 6px 24px rgba(17, 24, 39, 0.06);
  cursor: text;
  transition: border-color 0.15s, box-shadow 0.15s;
}

.chat-input:focus-within {
  border-color: var(--el-color-primary-light-5);
  box-shadow: 0 1px 2px rgba(17, 24, 39, 0.04), 0 8px 28px rgba(53, 99, 233, 0.1);
}

.chat-input :deep(.el-textarea__inner) {
  padding: 2px 0;
  font-size: 15px;
  line-height: 1.7;
  color: var(--el-text-color-primary);
  background: transparent;
  border: none;
  box-shadow: none;
}

.chat-input :deep(.el-textarea__inner::placeholder) {
  color: var(--el-text-color-placeholder);
}

.chat-input__bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}

.chat-input__tools {
  display: flex;
  align-items: center;
  gap: 10px;
  min-width: 0;
}

.chat-input__hint {
  font-size: 12px;
  color: var(--el-text-color-placeholder);
  user-select: none;
}

.chat-input__actions {
  display: flex;
  align-items: center;
  gap: 10px;
}

.chat-input__count {
  font-size: 12px;
  color: var(--el-text-color-secondary);
}

.chat-input__count.is-full {
  color: var(--el-color-danger);
}

.chat-send {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 34px;
  height: 34px;
  padding: 0;
  color: #fff;
  background-color: var(--el-color-primary);
  border: none;
  border-radius: 50%;
  cursor: pointer;
  transition: background-color 0.15s, transform 0.1s;
}

.chat-send svg {
  width: 18px;
  height: 18px;
}

.chat-send:hover:not(:disabled) {
  background-color: var(--el-color-primary-dark-2);
}

.chat-send:active:not(:disabled) {
  transform: scale(0.94);
}

.chat-send:disabled {
  cursor: not-allowed;
  background-color: var(--el-color-info-light-7);
}

.chat-send.is-pending:disabled {
  background-color: var(--el-color-primary-light-5);
}

.chat-send__spinner {
  width: 14px;
  height: 14px;
  border: 2px solid rgba(255, 255, 255, 0.45);
  border-top-color: #fff;
  border-radius: 50%;
  animation: chat-spin 0.8s linear infinite;
}

@keyframes chat-spin {
  to {
    transform: rotate(360deg);
  }
}
</style>
