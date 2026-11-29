// @vitest-environment jsdom
import { afterEach, describe, expect, it, vi } from 'vitest'

vi.mock('../src/mock/index.js', () => ({
  USE_MOCK: true,
  MOCK_DELAY_MS: 0
}))

const { mount } = await import('./helpers/mount')
const { default: ToolCallCard } = await import('../src/components/ToolCallCard.vue')

let mounted = null

afterEach(() => {
  if (mounted) {
    mounted.unmount()
    mounted = null
  }
})

describe('契约 v1.6：提示词注入联动', () => {
  it('疑似注入升级的审批：工具卡片显示标记', async () => {
    mounted = await mount(ToolCallCard, {
      toolCall: {
        toolCallId: 'tool_5b2c9e01d3aa',
        basedOnRequestId: 'req_3f9a1c0b7d2e',
        user: 'admin',
        toolName: 'update_record',
        arguments: { recordId: 1002, status: 'ARCHIVED' },
        decision: 'REQUIRE_APPROVAL',
        denyReason: null,
        message: '该操作依据的问答疑似包含提示词注入，写操作已升级为部门经理审批，网关未执行。',
        executed: false,
        result: null,
        record: { recordId: 1002, title: '季度采购对账单', owner: 'user', status: 'OPEN', deleted: false, updatedAt: '2026-11-22T10:00:00.000+08:00' },
        approvalId: 'apr_000000000001',
        injectionEscalated: true,
        createdAt: '2026-11-29T15:03:21.512+08:00'
      }
    })
    expect(mounted.el.querySelector('.tool-call-card__header').textContent).toContain('疑似提示词注入，已升级审批')
    expect(mounted.el.textContent).toContain('疑似包含提示词注入')
  })

  it('普通审批不显示注入标记', async () => {
    mounted = await mount(ToolCallCard, {
      toolCall: {
        toolCallId: 'tool_5b2c9e01d3ab',
        basedOnRequestId: null,
        user: 'admin',
        toolName: 'delete_record',
        arguments: { recordId: 1001 },
        decision: 'REQUIRE_APPROVAL',
        denyReason: null,
        message: '该操作需要部门经理审批，网关未执行。',
        executed: false,
        result: null,
        record: null,
        approvalId: 'apr_000000000002',
        createdAt: '2026-11-29T15:03:21.512+08:00'
      }
    })
    expect(mounted.el.textContent).not.toContain('疑似提示词注入')
  })
})
