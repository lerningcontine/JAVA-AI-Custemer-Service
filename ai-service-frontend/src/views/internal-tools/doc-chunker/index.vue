<template>
  <div class="doc-chunker-page">
    <!-- 角色守卫：仅超级管理员 / 管理员可用 -->
    <el-result v-if="!isAdmin" icon="warning" title="无权访问" sub-title="内部工具仅对超级管理员和管理员开放">
      <template #extra>
        <el-button type="primary" @click="router.push('/dashboard')">返回工作台</el-button>
      </template>
    </el-result>

    <template v-else>
      <div class="page-head">
        <div>
          <h2>文档提取与切块</h2>
          <p class="subtitle">
            支持 PDF / DOCX / DOC / Markdown 内容提取，可选择「只提取」或「提取并切块」；切片方式支持符号递归固定长度与滑动窗口重叠切片
          </p>
        </div>
        <el-tag type="warning" effect="light" size="small">内部工具 · 仅管理员</el-tag>
      </div>

      <el-tabs v-model="activeTab" class="work-tabs">
        <!-- ========== 文件提取与切块 ========== -->
        <el-tab-pane label="文件提取与切块" name="file">
          <el-row :gutter="16">
            <el-col :xs="24" :md="10" :lg="8">
              <el-card shadow="never" class="panel">
                <template #header><span>1. 上传文档与参数</span></template>

                <el-upload
                  ref="uploadRef"
                  class="upload-box"
                  drag
                  action="#"
                  :auto-upload="false"
                  :limit="1"
                  accept=".pdf,.docx,.doc,.md,.markdown,.txt"
                  :on-change="onFileChange"
                  :on-exceed="onExceed"
                >
                  <el-icon class="el-icon--upload"><UploadFilled /></el-icon>
                  <div class="el-upload__text">将文件拖到此处，或<em>点击选择</em></div>
                  <template #tip>
                    <div class="el-upload__tip">
                      支持 PDF、DOCX、DOC、MD、TXT，单文件不超过 {{ config.maxFileSizeMb || 20 }} MB
                    </div>
                  </template>
                </el-upload>

                <el-form label-position="top" class="param-form">
                  <el-form-item label="处理类型">
                    <el-radio-group v-model="params.mode" class="full-radio">
                      <el-radio-button value="extract_only">只提取</el-radio-button>
                      <el-radio-button value="extract_and_chunk">提取并切块</el-radio-button>
                    </el-radio-group>
                    <div class="field-tip">
                      {{ params.mode === 'extract_only' ? '仅解析文件内容并返回全文，不执行切块' : '解析文件内容后按所选切片方式生成切块结果' }}
                    </div>
                  </el-form-item>

                  <template v-if="params.mode === 'extract_and_chunk'">
                    <el-form-item label="切片方式">
                      <el-radio-group v-model="params.strategy" class="full-radio">
                        <el-radio-button value="recursive_symbol">符号递归固定长度</el-radio-button>
                        <el-radio-button value="overlap_window">滑动窗口重叠切片</el-radio-button>
                      </el-radio-group>
                      <div class="field-tip">
                        {{ params.strategy === 'recursive_symbol'
                          ? '按「段落 → 换行 → 句末标点 → 逗号 → 空格 → 字符」由粗到细递归，优先在符号边界落块'
                          : '固定块长、步长 = 块长 − 重叠；相邻块严格共享 overlap 个字符，不依赖分隔符' }}
                      </div>
                    </el-form-item>

                    <el-form-item label="切块长度 chunkSize（字符）">
                      <div class="param-row">
                        <el-slider v-model="params.chunkSize" :min="minSize" :max="4000" :step="50" style="flex: 1" />
                        <el-input-number v-model="params.chunkSize" :min="minSize" :max="maxSize" controls-position="right" style="width: 108px" />
                      </div>
                    </el-form-item>

                    <el-form-item label="重叠长度 chunkOverlap（字符）">
                      <div class="param-row">
                        <el-slider v-model="params.chunkOverlap" :min="0" :max="Math.min(1000, params.chunkSize - 1)" :step="10" style="flex: 1" />
                        <el-input-number v-model="params.chunkOverlap" :min="0" :max="Math.max(0, params.chunkSize - 1)" controls-position="right" style="width: 108px" />
                      </div>
                      <div v-if="params.strategy === 'overlap_window'" class="field-tip">
                        实际步长 {{ Math.max(1, params.chunkSize - params.chunkOverlap) }} 字符；重叠会在相邻块之间严格保留
                      </div>
                    </el-form-item>

                    <template v-if="params.strategy === 'recursive_symbol'">
                      <el-form-item label="分隔符策略（由粗到细递归）">
                        <el-select v-model="separatorPreset" @change="onPresetChange" style="width: 100%">
                          <el-option label="经典中英混合（推荐）" value="classic" />
                          <el-option label="仅中文优先" value="zh" />
                          <el-option label="仅段落与换行" value="paragraph" />
                          <el-option label="自定义" value="custom" />
                        </el-select>
                      </el-form-item>

                      <el-form-item v-if="separatorPreset === 'custom'" label="自定义分隔符（每行一个）">
                        <el-input
                          v-model="customSeparators"
                          type="textarea"
                          :rows="5"
                          placeholder="\n\n&#10;\n&#10;。&#10;！&#10;？&#10;，&#10; "
                        />
                        <div class="field-tip">支持 \n\n、\n、\t、空格 等转义写法；末尾自动追加单字符兜底</div>
                      </el-form-item>
                    </template>
                  </template>

                  <el-form-item>
                    <div class="switch-row">
                      <span>规范化空白</span>
                      <el-switch v-model="params.normalize" />
                    </div>
                    <div v-if="params.mode === 'extract_and_chunk'" class="switch-row">
                      <span>返回提取全文</span>
                      <el-switch v-model="params.includeFullText" />
                    </div>
                  </el-form-item>
                </el-form>

                <el-button type="primary" size="large" style="width: 100%" :loading="loading" :disabled="!selectedFile" @click="runExtract">
                  <el-icon><DocumentChecked /></el-icon>&nbsp;{{ params.mode === 'extract_only' ? '开始提取全文' : '开始提取并切块' }}
                </el-button>
              </el-card>
            </el-col>

            <el-col :xs="24" :md="14" :lg="16">
              <el-card shadow="never" class="panel result-panel">
                <template #header>
                  <div class="card-header">
                    <span>2. {{ params.mode === 'extract_only' ? '提取结果' : '切块结果' }}</span>
                    <div v-if="result" class="header-actions">
                      <el-button size="small" @click="download('json')">导出 JSON</el-button>
                      <el-button size="small" @click="download('txt')">导出 TXT</el-button>
                      <el-button v-if="canUpload" type="success" size="small" :loading="uploading" @click="openUploadDialog">
                        上传到向量知识库
                      </el-button>
                    </div>
                  </div>
                </template>

                <el-empty v-if="!result" :description="params.mode === 'extract_only' ? '上传文件后点击「开始提取全文」' : '上传文件并设置参数后点击「开始提取并切块」'" />

                <template v-else>
                  <el-alert v-if="result.warnings?.length" type="warning" :closable="false" show-icon class="result-alert">
                    <div v-for="(w, i) in result.warnings" :key="i">• {{ w }}</div>
                  </el-alert>

                  <el-descriptions :column="4" border size="small" class="stat-desc">
                    <el-descriptions-item label="解析后端">{{ result.extractor }}</el-descriptions-item>
                    <el-descriptions-item label="提取字符数">{{ result.charCount }}</el-descriptions-item>
                    <el-descriptions-item :label="result.mode === 'extract_only' ? '处理类型' : '切块数'">
                      {{ result.mode === 'extract_only' ? '只提取' : result.chunkCount }}
                    </el-descriptions-item>
                    <el-descriptions-item label="耗时">{{ result.elapsedMs }} ms</el-descriptions-item>
                    <el-descriptions-item label="文件">{{ result.fileName }}</el-descriptions-item>
                    <el-descriptions-item v-if="result.mode !== 'extract_only'" label="切片方式">
                      {{ result.strategy === 'overlap_window' ? '滑动窗口重叠' : '符号递归固定长度' }}
                    </el-descriptions-item>
                    <el-descriptions-item v-if="result.mode !== 'extract_only'" label="块长 / 重叠">
                      {{ result.chunkSize }} / {{ result.chunkOverlap }}
                    </el-descriptions-item>
                    <el-descriptions-item label="正文块数">{{ result.blockCount }}</el-descriptions-item>
                    <el-descriptions-item v-if="result.mode !== 'extract_only'" label="分隔符数">
                      {{ result.separators?.length || 0 }}
                    </el-descriptions-item>
                  </el-descriptions>

                  <template v-if="result.mode === 'extract_only'">
                    <div class="view-switch">
                      <el-button size="small" @click="copyText(result.fullText || '')">复制全文</el-button>
                    </div>
                    <div class="full-text-box">{{ result.fullText || '（未提取到文本内容）' }}</div>
                  </template>

                  <template v-else>
                    <el-radio-group v-model="resultView" size="small" class="view-switch">
                      <el-radio-button value="chunks">切块列表（{{ result.chunks?.length || 0 }}）</el-radio-button>
                      <el-radio-button v-if="result.fullText != null" value="full">提取全文</el-radio-button>
                    </el-radio-group>

                    <div v-if="resultView === 'full'" class="full-text-box">{{ result.fullText }}</div>

                    <div v-else class="chunk-list">
                      <div v-for="chunk in result.chunks" :key="chunk.index" class="chunk-item">
                        <div class="chunk-meta">
                          <el-tag size="small" type="primary" effect="plain">#{{ chunk.index + 1 }}</el-tag>
                          <span class="chunk-pos">位置 {{ chunk.start }}–{{ chunk.end }}</span>
                          <span class="chunk-pos">{{ chunk.length }} 字</span>
                          <el-button link type="primary" size="small" @click="copyText(chunk.text)">复制</el-button>
                        </div>
                        <div class="chunk-text">{{ chunk.text }}</div>
                      </div>
                    </div>
                  </template>
                </template>
              </el-card>
            </el-col>
          </el-row>
        </el-tab-pane>

        <!-- ========== 文本直接切块（调试分隔符与切片方式） ========== -->
        <el-tab-pane label="文本直接切块（参数调试）" name="text">
          <el-row :gutter="16">
            <el-col :xs="24" :md="12">
              <el-card shadow="never" class="panel">
                <template #header><span>输入待切块文本</span></template>
                <el-input v-model="textInput" type="textarea" :rows="12" placeholder="粘贴中文或英文段落，用当前切片方式实时验证切块效果…" />
                <div class="text-actions">
                  <el-button type="primary" :loading="loading" @click="runSplitText">按当前参数切块</el-button>
                  <el-button @click="textInput = ''; textResult = null">清空</el-button>
                </div>
                <div class="param-row" style="margin-top: 14px">
                  <span class="inline-label">切片方式</span>
                  <el-select v-model="params.strategy" size="small" style="width: 190px">
                    <el-option label="符号递归固定长度" value="recursive_symbol" />
                    <el-option label="滑动窗口重叠切片" value="overlap_window" />
                  </el-select>
                </div>
                <div class="param-row" style="margin-top: 10px">
                  <span class="inline-label">块长</span>
                  <el-input-number v-model="params.chunkSize" :min="minSize" :max="maxSize" size="small" />
                  <span class="inline-label">重叠</span>
                  <el-input-number v-model="params.chunkOverlap" :min="0" :max="Math.max(0, params.chunkSize - 1)" size="small" />
                </div>
                <div class="field-tip" style="margin-top: 8px">
                  与文件页共用切片方式与长度参数；{{ params.strategy === 'recursive_symbol' ? '当前分隔符预设：' + separatorPresetLabel : '滑动窗口不依赖分隔符' }}
                </div>
              </el-card>
            </el-col>
            <el-col :xs="24" :md="12">
              <el-card shadow="never" class="panel">
                <template #header>
                  <span>切块结果 {{ textResult ? `（共 ${textResult.chunkCount} 块）` : '' }}</span>
                </template>
                <el-empty v-if="!textResult" description="点击左侧按钮查看切块结果" />
                <div v-else class="chunk-list compact">
                  <div v-for="chunk in textResult.chunks" :key="chunk.index" class="chunk-item">
                    <div class="chunk-meta">
                      <el-tag size="small" type="primary" effect="plain">#{{ chunk.index + 1 }}</el-tag>
                      <span class="chunk-pos">位置 {{ chunk.start }}–{{ chunk.end }}</span>
                      <span class="chunk-pos">{{ chunk.length }} 字</span>
                      <el-button link type="primary" size="small" @click="copyText(chunk.text)">复制</el-button>
                    </div>
                    <div class="chunk-text">{{ chunk.text }}</div>
                  </div>
                </div>
              </el-card>
            </el-col>
          </el-row>
        </el-tab-pane>
      </el-tabs>

      <!-- ========== 切块上传向量知识库 ========== -->
      <el-dialog v-model="uploadDialogVisible" title="上传到向量知识库" width="700px" :close-on-click-modal="false">
        <template v-if="!uploadResult">
          <el-alert type="info" :closable="false" show-icon class="upload-alert">
            将把本次 <b>{{ result?.chunks?.length || 0 }}</b> 个切块向量化（{{ kbModel || 'bge-m3' }}，{{ kbDimension || 1024 }} 维）后写入向量知识库；同一文件 + 文件类型重复上传按块序号覆盖，不会重复堆积。
          </el-alert>
          <el-form label-position="top" class="meta-form">
            <el-form-item label="文件类型（必选，来自「RAG 知识管理」的知识类型）" required>
              <el-select v-model="uploadForm.category" placeholder="请选择业务文件类型" style="width: 100%">
                <el-option v-for="c in kbCategories" :key="c" :label="c" :value="c" />
              </el-select>
            </el-form-item>
            <el-form-item label="资料等级（必选，L1 绝密 → L4 公开，默认 L4）" required>
              <el-select v-model="uploadForm.level" placeholder="请选择资料等级" style="width: 100%">
                <el-option v-for="l in kbLevels" :key="l.code" :label="`${l.code} ${l.label}`" :value="l.code" />
              </el-select>
            </el-form-item>
            <el-form-item label="备注">
              <el-input v-model="uploadForm.remark" type="textarea" :rows="3" maxlength="500" show-word-limit
                        placeholder="例如：2026 版制度、首批入库、仅供内部查阅…" />
            </el-form-item>
          </el-form>
          <div class="field-tip">
            <b>每个切块</b>都会携带「文件类型」「资料等级」「备注」三个业务元信息，并自动附带来源文件、块序号与偏移、切片策略、模型与维度、入库时间等溯源信息。
          </div>
        </template>

        <template v-else>
          <el-result icon="success" title="入库完成"
                     :sub-title="`共 ${uploadResult.indexed} 个切块` + (uploadResult.skipped ? `，跳过 ${uploadResult.skipped} 个空块` : '') + `，耗时 ${uploadResult.elapsedMs} ms`" />
          <el-descriptions :column="3" border size="small" class="upload-desc">
            <el-descriptions-item label="文件类型">{{ uploadResult.category }}</el-descriptions-item>
            <el-descriptions-item label="资料等级">{{ uploadResult.level }} {{ levelLabel(uploadResult.level) }}</el-descriptions-item>
            <el-descriptions-item label="备注">{{ uploadResult.remark || '（无）' }}</el-descriptions-item>
            <el-descriptions-item label="档案 ID">{{ uploadResult.archiveId }}</el-descriptions-item>
            <el-descriptions-item label="向量维度">{{ uploadResult.dimension }}</el-descriptions-item>
            <el-descriptions-item label="知识库总块数">{{ uploadResult.storeSize }}</el-descriptions-item>
            <el-descriptions-item label="模型">{{ uploadResult.model }}</el-descriptions-item>
          </el-descriptions>
          <div class="meta-title">每块元信息（{{ uploadResult.chunks?.length || 0 }} 条）</div>
          <el-table :data="uploadResult.chunks" size="small" border max-height="260">
            <el-table-column prop="chunkId" label="chunkId" min-width="160" show-overflow-tooltip />
            <el-table-column prop="category" label="文件类型" width="100" />
            <el-table-column prop="remark" label="备注" min-width="120" show-overflow-tooltip />
            <el-table-column label="位置" width="110">
              <template #default="{ row }">{{ row.start }}–{{ row.end }}</template>
            </el-table-column>
            <el-table-column prop="index" label="块序" width="70" />
            <el-table-column prop="dimension" label="维度" width="80" />
          </el-table>
          <el-alert v-if="uploadResult.warnings?.length" type="warning" :closable="false" class="upload-alert">
            <div v-for="(w, i) in uploadResult.warnings" :key="i">• {{ w }}</div>
          </el-alert>
        </template>

        <template #footer>
          <el-button @click="uploadDialogVisible = false">关闭</el-button>
          <el-button v-if="!uploadResult" type="primary" :loading="uploading" :disabled="!uploadForm.category" @click="submitUpload">
            确认上传
          </el-button>
          <el-button v-else type="primary" @click="openKbList">查看已入库切块</el-button>
        </template>
      </el-dialog>

      <!-- ========== 已入库切块及元信息 ========== -->
      <el-dialog v-model="kbListVisible" title="向量知识库 · 已入库切块" width="900px">
        <el-alert type="info" :closable="false" show-icon class="upload-alert">
          当前知识库共 {{ kbTotal }} 条切块，以下展示每块携带的元信息。
        </el-alert>
        <el-table :data="kbList" size="small" border max-height="460">
          <el-table-column prop="chunkId" label="chunkId" min-width="170" show-overflow-tooltip />
          <el-table-column prop="title" label="来源文件" min-width="150" show-overflow-tooltip />
          <el-table-column prop="category" label="文件类型" width="100" />
          <el-table-column prop="remark" label="备注" min-width="120" show-overflow-tooltip />
          <el-table-column label="位置" width="110">
            <template #default="{ row }">{{ row.start }}–{{ row.end }}</template>
          </el-table-column>
          <el-table-column prop="model" label="模型" width="100" />
          <el-table-column prop="dimension" label="维度" width="80" />
        </el-table>
        <template #footer>
          <el-button @click="kbListVisible = false">关闭</el-button>
        </template>
      </el-dialog>
    </template>
  </div>
</template>

<script setup>
import { computed, onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { useMenuStore } from '@/stores/menu'
import { docToolApi } from '@/api/docTool'
import { vectorStoreApi } from '@/api/vectorStore'

const router = useRouter()
const menuStore = useMenuStore()
const isAdmin = computed(() => menuStore.hasRole('ROLE_ADMIN') || menuStore.hasRole('ROLE_MANAGER'))

const activeTab = ref('file')
const loading = ref(false)
const selectedFile = ref(null)
const uploadRef = ref(null)
const result = ref(null)
const textResult = ref(null)
const textInput = ref('')
const resultView = ref('chunks')
const config = ref({})
const separatorPreset = ref('classic')
const customSeparators = ref('\\n\\n\n\\n\n。\n！\n？\n；\n，\n. \n \n')

// ===== 向量知识库上传（带业务元信息）=====
const canUpload = computed(() =>
  !!result.value && result.value.mode !== 'extract_only' && (result.value.chunks?.length || 0) > 0)
const uploadDialogVisible = ref(false)
const uploading = ref(false)
const uploadResult = ref(null)
const uploadForm = reactive({ category: '', level: 'L4', remark: '' })
const kbCategories = ref(['军工', '个人资料', '公司资料'])
const kbLevels = ref([
  { code: 'L1', label: '绝密' },
  { code: 'L2', label: '机密' },
  { code: 'L3', label: '内部' },
  { code: 'L4', label: '公开' }
])
const kbDefaultLevel = ref('L4')
const kbModel = ref('bge-m3')
const kbDimension = ref(1024)
const kbListVisible = ref(false)
const kbList = ref([])
const kbTotal = ref(0)

const params = reactive({
  mode: 'extract_and_chunk',
  strategy: 'recursive_symbol',
  chunkSize: 500,
  chunkOverlap: 50,
  normalize: true,
  includeFullText: false
})

const minSize = computed(() => config.value.minChunkSize || 50)
const maxSize = computed(() => config.value.maxChunkSize || 10000)
const separatorPresetLabel = computed(() => ({
  classic: '经典中英混合', zh: '仅中文优先', paragraph: '仅段落与换行', custom: '自定义'
})[separatorPreset.value])

const PRESETS = {
  classic: ['\n\n', '\n', '。', '！', '？', '；', '，', '. ', '.', '! ', '?', '; ', ', ', ' ', ''],
  zh: ['\n\n', '\n', '。', '！', '？', '；', '，', '、', ' ', ''],
  paragraph: ['\n\n', '\n', ' ', '']
}

function currentSeparators() {
  if (separatorPreset.value !== 'custom') return PRESETS[separatorPreset.value]
  const lines = customSeparators.value.split('\n')
  return lines
    .map((line) => line.replace(/\\n/g, '\n').replace(/\\t/g, '\t').replace(/^空格$/, ' '))
    .filter((line, idx, arr) => line !== '' || idx === arr.length - 1)
}

function onPresetChange() {
  if (separatorPreset.value === 'custom') {
    customSeparators.value = '\\n\\n\n\\n\n。\n！\n？\n，\n '
  }
}

function onFileChange(file) {
  selectedFile.value = file.raw
  result.value = null
}

function onExceed() {
  ElMessage.warning('一次只能上传一个文件，请先移除已选文件')
}

function buildFormData() {
  const fd = new FormData()
  fd.append('file', selectedFile.value)
  fd.append('mode', params.mode)
  fd.append('strategy', params.strategy)
  fd.append('chunkSize', params.chunkSize)
  fd.append('chunkOverlap', params.chunkOverlap)
  fd.append('normalize', params.normalize)
  fd.append('includeFullText', params.includeFullText)
  currentSeparators().forEach((sep) => fd.append('separators', sep))
  return fd
}

async function runExtract() {
  if (!selectedFile.value) return
  loading.value = true
  try {
    const res = await docToolApi.extractFile(buildFormData())
    result.value = res.data
    resultView.value = 'chunks'
    ElMessage.success(res.data.mode === 'extract_only'
      ? `提取完成，共 ${res.data.charCount} 字`
      : `提取完成，共 ${res.data.chunkCount} 个切块`)
  } finally {
    loading.value = false
  }
}

async function runSplitText() {
  if (!textInput.value.trim()) {
    ElMessage.warning('请先输入待切块文本')
    return
  }
  loading.value = true
  try {
    const res = await docToolApi.splitText({
      text: textInput.value,
      mode: 'extract_and_chunk',
      strategy: params.strategy,
      chunkSize: params.chunkSize,
      chunkOverlap: params.chunkOverlap,
      separators: currentSeparators(),
      normalize: params.normalize,
      includeFullText: false
    })
    textResult.value = res.data
    ElMessage.success(`切块完成，共 ${res.data.chunkCount} 块`)
  } finally {
    loading.value = false
  }
}

async function copyText(text) {
  try {
    await navigator.clipboard.writeText(text)
    ElMessage.success('已复制')
  } catch (e) {
    ElMessage.warning('复制失败，请手动选择文本')
  }
}

function download(type) {
  if (!result.value) return
  const data = result.value
  const extractOnly = data.mode === 'extract_only'
  const baseName = (data.fileName || 'document').replace(/\.[^.]+$/, '')
  let content, filename, mime
  if (type === 'json') {
    content = JSON.stringify(data, null, 2)
    filename = `${baseName}-${extractOnly ? 'extract' : 'chunks'}.json`
    mime = 'application/json;charset=utf-8'
  } else {
    content = extractOnly
      ? (data.fullText || '')
      : data.chunks.map((c) => `----- CHUNK #${c.index + 1} [${c.start}-${c.end}] -----\n${c.text}`).join('\n\n')
    filename = `${baseName}-${extractOnly ? 'extract' : 'chunks'}.txt`
    mime = 'text/plain;charset=utf-8'
  }
  const blob = new Blob([content], { type: mime })
  const url = URL.createObjectURL(blob)
  const a = document.createElement('a')
  a.href = url
  a.download = filename
  a.click()
  URL.revokeObjectURL(url)
}

async function openUploadDialog() {
  if (!canUpload.value) return
  uploadResult.value = null
  await refreshKbTypes()
  if (!kbCategories.value.includes(uploadForm.category)) {
    uploadForm.category = kbCategories.value[0] || ''
  }
  if (!kbLevels.value.some((l) => l.code === uploadForm.level)) {
    uploadForm.level = kbDefaultLevel.value || 'L4'
  }
  uploadDialogVisible.value = true
}

function levelLabel(code) {
  return kbLevels.value.find((l) => l.code === code)?.label || ''
}

// 文件类型列表来自「RAG 知识管理」中的知识类型，弹窗打开时刷新一次
async function refreshKbTypes() {
  try {
    const res = await vectorStoreApi.getConfig()
    if (Array.isArray(res.data?.categories) && res.data.categories.length) {
      kbCategories.value = res.data.categories
    }
    if (res.data?.model) kbModel.value = res.data.model
    if (res.data?.dimension) kbDimension.value = res.data.dimension
    if (Array.isArray(res.data?.levels) && res.data.levels.length) {
      kbLevels.value = res.data.levels
    }
    if (res.data?.defaultLevel) {
      kbDefaultLevel.value = res.data.defaultLevel
      if (!uploadForm.level) uploadForm.level = res.data.defaultLevel
    }
  } catch (e) {
    // 向量服务未就绪时保留现有分类
  }
}

async function submitUpload() {
  if (!uploadForm.category) {
    ElMessage.warning('请选择文件类型')
    return
  }
  if (!uploadForm.level) {
    ElMessage.warning('请选择资料等级')
    return
  }
  uploading.value = true
  try {
    const d = result.value
    const payload = {
      title: d.fileName,
      category: uploadForm.category,
      level: uploadForm.level,
      remark: uploadForm.remark,
      fileType: d.fileType,
      strategy: d.strategy,
      chunkSize: d.chunkSize,
      chunkOverlap: d.chunkOverlap,
      chunks: (d.chunks || []).map((c) => ({
        index: c.index, start: c.start, end: c.end, length: c.length, text: c.text
      }))
    }
    const res = await vectorStoreApi.index(payload)
    uploadResult.value = res.data
    ElMessage.success(`已写入向量知识库：${res.data.indexed} 个切块（等级 ${res.data.level}），每块均含文件类型、资料等级与备注元信息`)
  } finally {
    uploading.value = false
  }
}

async function openKbList() {
  try {
    const res = await vectorStoreApi.list()
    kbList.value = res.data.chunks || []
    kbTotal.value = res.data.total || 0
    kbListVisible.value = true
  } catch (e) {
    // 拦截器已提示
  }
}

onMounted(async () => {
  if (!isAdmin.value) return
  try {
    const res = await docToolApi.getConfig()
    config.value = res.data || {}
    if (config.value.defaultMode) params.mode = config.value.defaultMode
    if (config.value.defaultStrategy) params.strategy = config.value.defaultStrategy
    params.chunkSize = config.value.defaultChunkSize || 500
    params.chunkOverlap = config.value.defaultChunkOverlap || 50
    params.normalize = config.value.defaultNormalize !== false
    if (Array.isArray(config.value.defaultSeparators) && config.value.defaultSeparators.length) {
      PRESETS.classic = config.value.defaultSeparators
    }
  } catch (e) {
    // 拦截器已提示错误；保留本地默认参数
  }
  await refreshKbTypes()
})
</script>

<style scoped>
.doc-chunker-page {
  max-width: 1480px;
  margin: 0 auto;
}

.page-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 16px;
  margin-bottom: 16px;
}

.page-head h2 {
  margin: 0 0 6px;
  font-size: 20px;
  font-weight: 600;
}

.subtitle {
  margin: 0;
  font-size: 13px;
  color: var(--app-text-secondary);
}

.work-tabs :deep(.el-tabs__header) {
  margin-bottom: 14px;
}

.panel {
  min-height: 560px;
}

.card-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.upload-box :deep(.el-upload-dragger) {
  padding: 18px 10px;
}

.param-form {
  margin-top: 16px;
}

.param-form :deep(.el-form-item) {
  margin-bottom: 14px;
}

.full-radio {
  width: 100%;
}

.full-radio :deep(.el-radio-button) {
  flex: 1;
}

.full-radio :deep(.el-radio-button__inner) {
  width: 100%;
}

.param-row {
  display: flex;
  align-items: center;
  gap: 12px;
  width: 100%;
}

.switch-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  width: 100%;
  padding: 5px 0;
  font-size: 13px;
  color: var(--app-text-secondary);
}

.field-tip {
  margin-top: 4px;
  font-size: 12px;
  color: #909399;
  line-height: 1.5;
}

.result-alert {
  margin-bottom: 12px;
}

.stat-desc {
  margin-bottom: 14px;
}

.view-switch {
  margin-bottom: 12px;
}

.chunk-list {
  max-height: 560px;
  overflow-y: auto;
  padding-right: 4px;
}

.chunk-list.compact {
  max-height: 520px;
}

.chunk-item {
  border: 1px solid var(--app-border);
  border-radius: 6px;
  padding: 10px 12px;
  margin-bottom: 10px;
  background: #fff;
}

.chunk-meta {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-bottom: 6px;
}

.chunk-pos {
  font-size: 12px;
  color: #909399;
}

.chunk-meta .el-button {
  margin-left: auto;
}

.chunk-text {
  font-size: 13px;
  line-height: 1.75;
  white-space: pre-wrap;
  word-break: break-word;
  color: var(--app-text);
}

.full-text-box {
  max-height: 560px;
  overflow: auto;
  white-space: pre-wrap;
  word-break: break-word;
  font-size: 13px;
  line-height: 1.75;
  background: #fafafa;
  border: 1px solid var(--app-border);
  border-radius: 6px;
  padding: 12px;
}

.text-actions {
  display: flex;
  gap: 8px;
  margin-top: 12px;
}

.inline-label {
  font-size: 13px;
  color: var(--app-text-secondary);
  white-space: nowrap;
}

.header-actions {
  display: flex;
  align-items: center;
  gap: 8px;
}

.upload-alert {
  margin-bottom: 14px;
}

.meta-form :deep(.el-form-item) {
  margin-bottom: 14px;
}

.upload-desc {
  margin-bottom: 14px;
}

.meta-title {
  font-size: 13px;
  font-weight: 600;
  margin: 4px 0 10px;
}
</style>
