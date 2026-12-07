<script setup>
import { computed, onMounted, ref } from 'vue'
import { Setting } from '@element-plus/icons-vue'

import { GUARD_STRATEGY, VERIFIER, labelText } from '@/constants/labels'
import {
  describeTestOptions,
  guardConfigState,
  loadGuardConfig,
  requestTestOptions,
  resetTestOptions,
  testOptions
} from '@/stores/testOptions'

/**
 * 问答输入框左下角的“测试选项”（v1.9，取代原演示页的运行面板）。
 * 只改变之后提问的生成要求或防护参数，发送和整个问答仍走真实模型。
 */
const optionsVisible = ref(false)

const config = computed(() => guardConfigState.config)

const strategyOptions = computed(() => (config.value?.availableStrategies ?? ['annotate', 'block'])
  .map((name) => ({ value: name, label: labelText(GUARD_STRATEGY, name) })))

const verifierOptions = computed(() => (config.value?.availableVerifiers ?? ['batch', 'per-claim'])
  .map((name) => ({ value: name, label: labelText(VERIFIER, name) })))

const defaultStrategyLabel = computed(() => {
  const name = config.value?.strategy
  return name ? `默认：${labelText(GUARD_STRATEGY, name)}` : '默认'
})

const defaultVerifierLabel = computed(() => {
  const name = config.value?.verifier
  return name ? `默认：${labelText(VERIFIER, name)}` : '默认'
})

const thresholdPlaceholder = computed(() => {
  const value = config.value?.blockThreshold
  return value === undefined || value === null ? '默认' : `默认 ${value}`
})

const active = computed(() => requestTestOptions() !== null)

const summary = computed(() => describeTestOptions(requestTestOptions()))

onMounted(loadGuardConfig)
</script>

<template>
  <div class="test-tools">
    <el-popover
      v-model:visible="optionsVisible"
      trigger="click"
      placement="top-start"
      :width="340"
      popper-class="test-tools-popper"
    >
      <template #reference>
        <button
          type="button"
          class="test-tools__btn"
          :class="{ 'is-active': active }"
          title="输出策略、拦截阈值、核验方式、允许自由发挥"
          @click.stop
        >
          <el-icon><Setting /></el-icon>
          <span>测试选项</span>
          <i
            v-if="active"
            class="test-tools__dot"
          />
        </button>
      </template>

      <div class="test-panel">
        <div class="test-panel__head">
          <div class="test-panel__title">
            测试选项
          </div>
          <div class="test-panel__sub">
            对之后的每次提问生效，直到清除。只改变这次问答的生成要求或防护参数，仍然调用真实模型。
          </div>
        </div>

        <el-form
          label-position="top"
          size="small"
          class="test-form"
        >
          <el-form-item label="输出策略">
            <el-select
              v-model="testOptions.strategy"
              :placeholder="defaultStrategyLabel"
              aria-label="输出策略"
            >
              <el-option
                value=""
                :label="defaultStrategyLabel"
              />
              <el-option
                v-for="option in strategyOptions"
                :key="option.value"
                :value="option.value"
                :label="option.label"
              />
            </el-select>
          </el-form-item>

          <el-form-item label="拦截阈值（block 策略下，证据不足比例超过该值即拦截）">
            <el-input-number
              v-model="testOptions.threshold"
              :min="0"
              :max="1"
              :step="0.1"
              :precision="2"
              :value-on-clear="null"
              :placeholder="thresholdPlaceholder"
              controls-position="right"
              aria-label="拦截阈值"
            />
          </el-form-item>

          <el-form-item label="核验方式">
            <el-select
              v-model="testOptions.verifier"
              :placeholder="defaultVerifierLabel"
              aria-label="核验方式"
            >
              <el-option
                value=""
                :label="defaultVerifierLabel"
              />
              <el-option
                v-for="option in verifierOptions"
                :key="option.value"
                :value="option.value"
                :label="option.label"
              />
            </el-select>
          </el-form-item>

          <div class="test-form__switch">
            <div>
              <div class="test-form__switch-title">
                允许自由发挥
              </div>
              <div class="test-form__switch-desc">
                生成时不再限定只用资料，模型会按常见做法补充，用来检验核验能否识别编造的内容。
              </div>
            </div>
            <el-switch
              v-model="testOptions.freeGeneration"
              aria-label="允许自由发挥"
            />
          </div>
        </el-form>

        <div class="test-panel__foot">
          <span class="test-panel__summary">{{ summary || '当前全部为默认设置' }}</span>
          <el-button
            link
            type="primary"
            :disabled="!active"
            @click="resetTestOptions"
          >
            恢复默认
          </el-button>
        </div>
      </div>
    </el-popover>
  </div>
</template>

<style scoped>
.test-tools {
  display: flex;
  align-items: center;
  gap: 6px;
  margin-left: -6px;
}

.test-tools__btn {
  position: relative;
  display: inline-flex;
  align-items: center;
  gap: 4px;
  padding: 3px 9px;
  font: inherit;
  font-size: 12px;
  color: var(--el-text-color-secondary);
  background: transparent;
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 999px;
  cursor: pointer;
  transition: color 0.15s, border-color 0.15s, background-color 0.15s;
}

.test-tools__btn:hover,
.test-tools__btn.is-active {
  color: var(--el-color-primary);
  border-color: var(--el-color-primary-light-5);
  background-color: var(--el-color-primary-light-9);
}

.test-tools__dot {
  width: 6px;
  height: 6px;
  margin-left: 2px;
  background-color: var(--el-color-primary);
  border-radius: 50%;
}

.test-panel__head {
  padding: 4px 4px 10px;
  border-bottom: 1px solid var(--el-border-color-lighter);
}

.test-panel__title {
  font-size: 15px;
  font-weight: 600;
  color: var(--el-text-color-primary);
}

.test-panel__sub {
  margin-top: 4px;
  font-size: 12px;
  line-height: 1.6;
  color: var(--el-text-color-secondary);
}

.test-form {
  margin-top: 10px;
}

.test-form :deep(.el-form-item) {
  margin-bottom: 12px;
}

.test-form :deep(.el-select),
.test-form :deep(.el-input-number) {
  width: 100%;
}

.test-form__switch {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
}

.test-form__switch-title {
  font-size: 13px;
  color: var(--el-text-color-regular);
}

.test-form__switch-desc {
  margin-top: 2px;
  font-size: 12px;
  line-height: 1.6;
  color: var(--el-text-color-secondary);
}

.test-panel__foot {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  margin-top: 12px;
  padding-top: 10px;
  border-top: 1px solid var(--el-border-color-lighter);
}

.test-panel__summary {
  font-size: 12px;
  color: var(--el-text-color-secondary);
}
</style>
