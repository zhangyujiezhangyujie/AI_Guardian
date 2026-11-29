<script setup>
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { ChatDotRound, Delete, Document, UploadFilled } from '@element-plus/icons-vue'

import { deleteDocument, getDocument, listDocuments, uploadDocument } from '@/api/knowledge'

/**
 * 知识库页（契约 7.3、7.4、7.12）：浏览全部文档与片段，上传 .md / .txt 文档，删除上传的文档。
 * 预置的 8 份制度文档只读。全文按纯文本显示，不渲染 Markdown、不使用 HTML 插值。
 */

const ACCEPT = '.md,.txt'
const MAX_FILE_BYTES = 1024 * 1024

const router = useRouter()

const documents = ref([])
const listLoading = ref(false)
const listError = ref('')

const current = ref(null)
const detailLoading = ref(false)
const tab = ref('chunks')

const uploading = ref(false)
const dragging = ref(false)
const fileInput = ref(null)

let detailToken = 0

const uploadedDocs = computed(() => documents.value.filter((d) => d.uploaded))
const builtInDocs = computed(() => documents.value.filter((d) => !d.uploaded))

const totalChunks = computed(() => documents.value.reduce((sum, d) => sum + d.chunkCount, 0))

async function loadList() {
  listLoading.value = true
  listError.value = ''
  try {
    documents.value = await listDocuments()
    if (!current.value && documents.value.length > 0) {
      openDocument(documents.value[0])
    }
  } catch (error) {
    listError.value = error.message
  } finally {
    listLoading.value = false
  }
}

async function openDocument(doc) {
  const token = ++detailToken
  current.value = { ...doc }
  detailLoading.value = true
  try {
    const detail = await getDocument(doc.documentId)
    if (token === detailToken) {
      current.value = { ...doc, ...detail }
    }
  } catch {
    if (token === detailToken) {
      current.value = null
    }
  } finally {
    if (token === detailToken) {
      detailLoading.value = false
    }
  }
}

function pickFile() {
  if (!uploading.value && fileInput.value) {
    fileInput.value.click()
  }
}

function onFileChange(event) {
  const [file] = event.target.files || []
  event.target.value = ''
  if (file) {
    upload(file)
  }
}

function onDrop(event) {
  dragging.value = false
  const [file] = event.dataTransfer ? event.dataTransfer.files : []
  if (file) {
    upload(file)
  }
}

async function upload(file) {
  const lower = file.name.toLowerCase()
  if (!lower.endsWith('.md') && !lower.endsWith('.txt')) {
    ElMessage.error('只支持 .md 或 .txt 文件')
    return
  }
  if (file.size > MAX_FILE_BYTES) {
    ElMessage.error('文件不能超过 1MB')
    return
  }
  uploading.value = true
  try {
    const summary = await uploadDocument(file)
    ElMessage.success(`已上传《${summary.title}》，切分为 ${summary.chunkCount} 个片段，现在可以在问答页提问了`)
    current.value = null
    documents.value = await listDocuments()
    openDocument(summary)
  } catch {
    // http.js 已弹出错误提示
  } finally {
    uploading.value = false
  }
}

async function remove(doc) {
  try {
    await deleteDocument(doc.documentId)
    ElMessage.success(`已删除《${doc.title}》`)
    if (current.value && current.value.documentId === doc.documentId) {
      current.value = null
    }
    await loadList()
  } catch {
    // http.js 已弹出错误提示
  }
}

function askAbout() {
  router.push('/chat')
}

onMounted(loadList)
</script>

<template>
  <div class="kb page-container">
    <div class="kb-header">
      <div>
        <h2 class="page-title">
          知识库
        </h2>
        <p class="kb-subtitle">
          问答时只从这里检索证据。共 {{ documents.length }} 份文档、{{ totalChunks }} 个片段；预置文档只读，上传的文档可以删除。
        </p>
      </div>
    </div>

    <div class="kb-body">
      <aside class="kb-side">
        <div
          class="kb-drop"
          :class="{ 'is-dragging': dragging, 'is-uploading': uploading }"
          role="button"
          tabindex="0"
          @click="pickFile"
          @keydown.enter.prevent="pickFile"
          @dragover.prevent="dragging = true"
          @dragleave.prevent="dragging = false"
          @drop.prevent="onDrop"
        >
          <input
            ref="fileInput"
            class="kb-drop__input"
            type="file"
            :accept="ACCEPT"
            @change="onFileChange"
          >
          <el-icon
            class="kb-drop__icon"
            :class="{ 'is-loading': uploading }"
            :size="28"
          >
            <UploadFilled />
          </el-icon>
          <div class="kb-drop__title">
            {{ uploading ? '正在上传并重建索引…' : '上传资料' }}
          </div>
          <div class="kb-drop__hint">
            拖入或点击选择 .md / .txt（UTF-8），第一行“# 标题”作为文档名，“## 小标题”分段
          </div>
        </div>

        <div
          v-loading="listLoading"
          class="kb-list"
        >
          <el-result
            v-if="listError"
            icon="error"
            title="知识库加载失败"
            :sub-title="listError"
          >
            <template #extra>
              <el-button
                type="primary"
                @click="loadList"
              >
                重试
              </el-button>
            </template>
          </el-result>

          <template v-else>
            <div
              v-if="uploadedDocs.length > 0"
              class="kb-group"
            >
              <div class="kb-group__title">
                上传的文档（{{ uploadedDocs.length }}）
              </div>
              <div
                v-for="doc in uploadedDocs"
                :key="doc.documentId"
                class="kb-doc"
                :class="{ 'is-active': current && current.documentId === doc.documentId }"
                @click="openDocument(doc)"
              >
                <el-icon
                  class="kb-doc__icon is-uploaded"
                  :size="18"
                >
                  <Document />
                </el-icon>
                <span class="kb-doc__main">
                  <span class="kb-doc__title">{{ doc.title }}</span>
                  <span class="kb-doc__meta">{{ doc.documentId }} · {{ doc.chunkCount }} 个片段 · {{ doc.charCount }} 字</span>
                </span>
                <el-popconfirm
                  :title="`删除《${doc.title}》？删除后不再参与检索。`"
                  confirm-button-text="删除"
                  cancel-button-text="取消"
                  confirm-button-type="danger"
                  width="240"
                  @confirm="remove(doc)"
                >
                  <template #reference>
                    <button
                      type="button"
                      class="kb-doc__delete"
                      title="删除"
                      @click.stop
                    >
                      <el-icon><Delete /></el-icon>
                    </button>
                  </template>
                </el-popconfirm>
              </div>
            </div>

            <div class="kb-group">
              <div class="kb-group__title">
                预置文档（{{ builtInDocs.length }}）
              </div>
              <div
                v-for="doc in builtInDocs"
                :key="doc.documentId"
                class="kb-doc"
                :class="{ 'is-active': current && current.documentId === doc.documentId }"
                @click="openDocument(doc)"
              >
                <el-icon
                  class="kb-doc__icon"
                  :size="18"
                >
                  <Document />
                </el-icon>
                <span class="kb-doc__main">
                  <span class="kb-doc__title">{{ doc.title }}</span>
                  <span class="kb-doc__meta">{{ doc.documentId }} · {{ doc.chunkCount }} 个片段 · {{ doc.charCount }} 字</span>
                </span>
              </div>
            </div>
          </template>
        </div>
      </aside>

      <section
        v-loading="detailLoading"
        class="kb-detail"
      >
        <el-empty
          v-if="!current"
          description="选择左侧文档查看内容"
        />
        <template v-else>
          <div class="kb-detail__head">
            <div class="kb-detail__title">
              《{{ current.title }}》
              <el-tag
                v-if="current.uploaded"
                size="small"
                type="primary"
              >
                上传
              </el-tag>
              <el-tag
                v-else
                size="small"
                type="info"
              >
                预置 · 只读
              </el-tag>
            </div>
            <el-button
              :icon="ChatDotRound"
              @click="askAbout"
            >
              去提问
            </el-button>
          </div>
          <div class="kb-detail__file">
            {{ current.fileName }}
          </div>

          <el-tabs
            v-if="current.chunks"
            v-model="tab"
          >
            <el-tab-pane
              :label="`检索片段（${current.chunks.length}）`"
              name="chunks"
            >
              <div
                v-for="chunk in current.chunks"
                :key="chunk.evidenceId"
                class="kb-chunk"
              >
                <div class="kb-chunk__head">
                  <span class="kb-chunk__id">{{ chunk.evidenceId }}</span>
                  <span class="kb-chunk__section">{{ chunk.section ?? '（无章节）' }}</span>
                </div>
                <div class="kb-content">{{ chunk.content }}</div>
              </div>
            </el-tab-pane>
            <el-tab-pane
              label="全文"
              name="content"
            >
              <div class="kb-content kb-content--full">{{ current.content }}</div>
            </el-tab-pane>
          </el-tabs>
        </template>
      </section>
    </div>
  </div>
</template>

<style scoped>
.kb-header {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
}

.kb-header .page-title {
  margin-bottom: 6px;
}

.kb-subtitle {
  margin: 0 0 20px;
  font-size: 13px;
  color: var(--el-text-color-secondary);
}

.kb-body {
  display: grid;
  grid-template-columns: 340px minmax(0, 1fr);
  gap: 20px;
  align-items: start;
}

.kb-side {
  display: flex;
  flex-direction: column;
  gap: 16px;
}

.kb-drop {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 6px;
  padding: 22px 18px;
  text-align: center;
  cursor: pointer;
  background-color: var(--el-bg-color);
  border: 1.5px dashed var(--el-border-color);
  border-radius: var(--ag-card-radius);
  transition: border-color 0.15s, background-color 0.15s;
}

.kb-drop:hover,
.kb-drop:focus-visible,
.kb-drop.is-dragging {
  outline: none;
  border-color: var(--el-color-primary);
  background-color: var(--el-color-primary-light-9);
}

.kb-drop.is-uploading {
  cursor: progress;
}

.kb-drop__input {
  display: none;
}

.kb-drop__icon {
  color: var(--el-color-primary);
}

.kb-drop__title {
  font-size: 15px;
  font-weight: 600;
  color: var(--el-text-color-primary);
}

.kb-drop__hint {
  font-size: 12px;
  line-height: 1.6;
  color: var(--el-text-color-secondary);
}

.kb-list {
  display: flex;
  flex-direction: column;
  gap: 16px;
  min-height: 120px;
}

.kb-group {
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.kb-group__title {
  padding: 0 4px 2px;
  font-size: 12px;
  color: var(--el-text-color-secondary);
}

.kb-doc {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 10px 10px 10px 12px;
  cursor: pointer;
  background-color: var(--el-bg-color);
  border: 1px solid var(--el-border-color-light);
  border-radius: 10px;
  transition: border-color 0.15s, background-color 0.15s;
}

.kb-doc:hover {
  border-color: var(--el-color-primary-light-5);
}

.kb-doc.is-active {
  border-color: var(--el-color-primary);
  background-color: var(--el-color-primary-light-9);
}

.kb-doc__icon {
  flex: none;
  color: var(--el-text-color-secondary);
}

.kb-doc__icon.is-uploaded {
  color: var(--el-color-primary);
}

.kb-doc__main {
  flex: 1;
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
}

.kb-doc__title {
  overflow: hidden;
  font-size: 14px;
  font-weight: 600;
  color: var(--el-text-color-primary);
  text-overflow: ellipsis;
  white-space: nowrap;
}

.kb-doc__meta {
  font-size: 12px;
  color: var(--el-text-color-secondary);
}

.kb-doc__delete {
  flex: none;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 28px;
  height: 28px;
  padding: 0;
  color: var(--el-text-color-secondary);
  background: transparent;
  border: none;
  border-radius: 6px;
  cursor: pointer;
}

.kb-doc__delete:hover {
  color: var(--el-color-danger);
  background-color: var(--el-color-danger-light-9);
}

.kb-detail {
  min-height: 420px;
  padding: 20px 24px;
  background-color: var(--el-bg-color);
  border: 1px solid var(--el-border-color-light);
  border-radius: var(--ag-card-radius);
}

.kb-detail__head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}

.kb-detail__title {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 18px;
  font-weight: 600;
  color: var(--el-text-color-primary);
}

.kb-detail__file {
  margin: 4px 0 8px;
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
  font-size: 12px;
  color: var(--el-text-color-placeholder);
}

.kb-content {
  font-size: 14px;
  line-height: 1.9;
  white-space: pre-wrap;
  overflow-wrap: anywhere;
  color: var(--el-text-color-regular);
}

.kb-chunk {
  margin-bottom: 12px;
  padding: 12px 14px;
  background-color: var(--el-fill-color-lighter);
  border-radius: 10px;
}

.kb-chunk__head {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-bottom: 6px;
}

.kb-chunk__id {
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
  font-size: 12px;
  color: var(--el-color-primary);
}

.kb-chunk__section {
  font-size: 13px;
  font-weight: 600;
  color: var(--el-text-color-primary);
}
</style>
