// @vitest-environment jsdom
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import axios from 'axios'
import { nextTick } from 'vue'

vi.mock('../src/mock/index.js', () => ({
  USE_MOCK: true,
  MOCK_DELAY_MS: 0
}))

const { mockAdapter } = await import('../src/mock/adapter')
const { resetUploads } = await import('../src/mock/fixtures/knowledge')
const { mount } = await import('./helpers/mount')
const { default: KnowledgeView } = await import('../src/views/KnowledgeView.vue')

const client = axios.create({ baseURL: '/api', adapter: mockAdapter })

async function call(promise) {
  try {
    const response = await promise
    return { status: response.status, data: response.data }
  } catch (error) {
    return { status: error.response.status, data: error.response.data }
  }
}

function form(name, content) {
  const data = new FormData()
  data.append('file', new File([content], name, { type: 'text/markdown' }))
  return data
}

async function flush() {
  for (let i = 0; i < 10; i++) {
    await new Promise((resolve) => setTimeout(resolve, 0))
    await nextTick()
  }
}

beforeEach(() => {
  resetUploads()
})

describe('Mock 知识库上传与删除（契约 7.12）', () => {
  it('上传后出现在列表末尾，可查看片段；删除后消失', async () => {
    const r = await call(client.post('/knowledge/documents', form('a.md', '# 差旅住宿标准\n\n## 住宿标准\n\n一线城市每晚不超过600元。\n\n## 超标处理\n\n超出部分个人承担。')))
    expect(r.status).toBe(201)
    expect(r.data).toMatchObject({ documentId: 'up001', title: '差旅住宿标准', chunkCount: 2, uploaded: true })

    const list = await call(client.get('/knowledge/documents'))
    expect(list.data.at(-1).documentId).toBe('up001')
    expect(list.data[0].uploaded).toBe(false)

    const detail = await call(client.get('/knowledge/documents/up001'))
    expect(detail.data.chunks.map((c) => c.evidenceId)).toEqual(['up001_chunk01', 'up001_chunk02'])
    expect((await call(client.get('/knowledge/evidence/up001_chunk02'))).data.section).toBe('超标处理')

    expect((await call(client.delete('/knowledge/documents/up001'))).status).toBe(204)
    expect((await call(client.get('/knowledge/documents/up001'))).status).toBe(404)
  })

  it('不支持的格式、空文件、同名文档返回 400；预置文档删除返回 403', async () => {
    expect((await call(client.post('/knowledge/documents', form('a.pdf', 'x')))).status).toBe(400)
    expect((await call(client.post('/knowledge/documents', form('a.md', '  ')))).status).toBe(400)
    const dup = await call(client.post('/knowledge/documents', form('x.md', '# 员工手册\n\n正文')))
    expect(dup.status).toBe(400)
    expect(dup.data.message).toContain('同名')
    const ro = await call(client.delete('/knowledge/documents/doc001'))
    expect(ro.status).toBe(403)
    expect(ro.data.errorCode).toBe('DOCUMENT_READ_ONLY')
  })

  it('txt 无标题行时用文件名作标题', async () => {
    const r = await call(client.post('/knowledge/documents', form('停车管理.txt', '员工车辆须登记。')))
    expect(r.data.title).toBe('停车管理')
  })
})

describe('KnowledgeView', () => {
  let mounted = null

  afterEach(() => {
    mounted.unmount()
  })

  it('列出预置文档并默认打开第一篇；上传后出现在“上传的文档”分组并被选中', async () => {
    mounted = await mount(KnowledgeView)
    await flush()
    const groups = () => [...mounted.el.querySelectorAll('.kb-group__title')].map((g) => g.textContent.trim())
    expect(groups()).toEqual(['预置文档（6）'])
    expect(mounted.el.querySelector('.kb-detail__title').textContent).toContain('员工手册')
    expect(mounted.el.querySelector('.kb-detail__title').textContent).toContain('预置')

    const input = mounted.el.querySelector('.kb-drop__input')
    Object.defineProperty(input, 'files', {
      value: [new File(['# 停车管理\n\n员工车辆须在公司登记后停入地下车库。'], '停车.md')],
      configurable: true
    })
    input.dispatchEvent(new Event('change'))
    await flush()

    expect(groups()).toEqual(['上传的文档（1）', '预置文档（6）'])
    expect(mounted.el.querySelector('.kb-detail__title').textContent).toContain('停车管理')
    expect(mounted.el.querySelector('.kb-chunk__id').textContent).toBe('up001_chunk01')
    expect(mounted.el.querySelectorAll('.kb-doc__delete')).toHaveLength(1)
  })
})
