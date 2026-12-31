<template>
  <div class="rag-page">
    <!-- 角色守卫：仅超级管理员 / 管理员可用 -->
    <el-result v-if="!isAdmin" icon="warning" title="无权访问" sub-title="内部工具仅对超级管理员和管理员开放">
      <template #extra>
        <el-button type="primary" @click="router.push('/dashboard')">返回工作台</el-button>
      </template>
    </el-result>

    <template v-else>
      <div class="page-head">
        <div>
          <h2>RAG 知识管理</h2>
          <p class="subtitle">
            按「类型」组织知识库：添加内容时先经过「文档提取切块」模块预览切块结果，确认无误后再向量化入库；每个切块携带类型、等级、备注等元信息，可直接用于语义检索
          </p>
        </div>
        <div class="head-right">
          <el-button size="small" class="threshold-btn" @click="openThresholdDialog">
            <el-icon><Setting /></el-icon>&nbsp;检索阈值 {{ Number(retrievalSettings.scoreThreshold).toFixed(2) }}
          </el-button>
          <span v-if="overview.chunkCount != null" class="overview-stat">
            {{ overview.typeCount || 0 }} 个类型 · {{ overview.archiveCount || 0 }} 篇文档 · {{ overview.chunkCount || 0 }} 个切块
          </span>
          <el-tag type="warning" effect="light" size="small">内部工具 · 仅管理员</el-tag>
        </div>
      </div>

      <el-row :gutter="16">
        <!-- 左侧：知识类型 -->
        <el-col :xs="24" :md="8" :lg="6">
          <el-card shadow="never" class="panel type-panel">
            <template #header>
              <div class="card-header">
                <span>知识类型（{{ types.length }}）</span>
                <el-button type="primary" size="small" @click="openTypeDialog()">
                  <el-icon><Plus /></el-icon>&nbsp;新建类型
                </el-button>
              </div>
            </template>

            <el-empty v-if="!types.length" :image-size="68" description="还没有知识类型，先点击右上角新建" />

            <div v-else class="type-list">
              <div
                v-for="t in types"
                :key="t.id"
                class="type-item"
                :class="{ active: t.id === activeTypeId }"
                @click="selectType(t.id)"
              >
                <div class="type-main">
                  <div class="type-name">
                    <span class="name-text">{{ t.name }}</span>
                    <el-tag v-if="t.builtin" size="small" effect="plain" type="info">内置</el-tag>
                  </div>
                  <div class="type-desc">{{ t.description || '暂无描述' }}</div>
                  <div class="type-stats">
                    <span>{{ t.docCount }} 篇文档</span>
                    <span class="dot">·</span>
                    <span>{{ t.chunkCount }} 个切块</span>
                  </div>
                  <div class="type-level-tag">
                    <el-tag size="small" :type="levelTagType(t.level)" effect="light">{{ t.level }} {{ levelLabel(t.level) }}</el-tag>
                    <span class="type-level-tip">资料等级（类型下文档继承）</span>
                  </div>
                </div>
                <div class="type-ops" @click.stop>
                  <el-button link type="primary" size="small" @click="openTypeDialog(t)">编辑</el-button>
                  <el-popconfirm
                    :title="`删除类型「${t.name}」将同时删除其下 ${t.docCount} 篇文档、${t.chunkCount} 个切块，确定删除？`"
                    confirm-button-text="删除"
                    cancel-button-text="取消"
                    width="280"
                    @confirm="removeType(t)"
                  >
                    <template #reference>
                      <el-button link type="danger" size="small">删除</el-button>
                    </template>
                  </el-popconfirm>
                </div>
              </div>
            </div>
          </el-card>
        </el-col>

        <!-- 右侧：类型下的文档 -->
        <el-col :xs="24" :md="16" :lg="18">
          <el-card shadow="never" class="panel doc-panel">
            <template #header>
              <div class="card-header">
                <span v-if="activeType">「{{ activeType.name }}」下的文档</span>
                <span v-else>类型下的文档</span>
                <div v-if="activeType" class="header-actions">
                  <el-button size="small" @click="openSearchDrawer">
                    <el-icon><Search /></el-icon>&nbsp;检索测试
                  </el-button>
                  <el-button type="primary" size="small" @click="openAddDialog">
                    <el-icon><Plus /></el-icon>&nbsp;添加内容（提取切块 → 入库）
                  </el-button>
                </div>
              </div>
            </template>

            <el-empty v-if="!activeType" :image-size="80" description="请先在左侧选择或创建一个知识类型" />

            <template v-else>
              <div class="type-banner">
                <div class="banner-left">
                  <el-tag effect="dark" type="primary">{{ activeType.name }}</el-tag>
                  <span class="banner-desc">{{ activeType.description || '暂无描述' }}</span>
                </div>
                <span class="banner-tip">添加流程：① 文档提取 / 切块并预览 → ② 确认切块无误后填写备注并入库（资料等级继承所属类型：{{ activeType.level }} {{ levelLabel(activeType.level) }}）</span>
              </div>

              <el-empty
                v-if="!archives.length"
                :image-size="80"
                description="该类型下暂无文档，点击右上角「添加内容」，先提取切块确认后再入库"
              />

              <el-table v-else :data="archives" size="small" border class="archive-table">
                <el-table-column label="文档标题" min-width="200" show-overflow-tooltip>
                  <template #default="{ row }">
                    <el-button link type="primary" class="title-link" @click="openArchiveChunks(row.archiveId, row.title)">
                      {{ row.title }}
                    </el-button>
                    <div class="sub-line">{{ row.archiveId }}</div>
                  </template>
                </el-table-column>
                <el-table-column label="等级" width="104" align="center">
                  <template #default="{ row }">
                    <el-tag size="small" :type="levelTagType(row.level)" effect="light">{{ row.level }} {{ row.levelLabel }}</el-tag>
                  </template>
                </el-table-column>
                <el-table-column label="入库方式" width="150">
                  <template #default="{ row }">
                    <el-tag size="small" :type="row.strategy === 'insert_only' ? 'info' : 'success'" effect="plain">
                      {{ strategyLabel(row) }}
                    </el-tag>
                    <div v-if="row.strategy !== 'insert_only'" class="sub-line">
                      {{ row.chunkSize }} / {{ row.chunkOverlap }}
                    </div>
                  </template>
                </el-table-column>
                <el-table-column label="切块数" width="80" align="center">
                  <template #default="{ row }">
                    <span class="num-strong">{{ row.chunkCount }}</span>
                  </template>
                </el-table-column>
                <el-table-column label="字符数" width="90" align="center">
                  <template #default="{ row }">{{ row.charCount }}</template>
                </el-table-column>
                <el-table-column prop="fileType" label="文件格式" width="90" align="center" />
                <el-table-column prop="remark" label="备注" min-width="150" show-overflow-tooltip>
                  <template #default="{ row }">{{ row.remark || '（无）' }}</template>
                </el-table-column>
                <el-table-column label="入库时间" width="150">
                  <template #default="{ row }">{{ formatTime(row.createdAt) }}</template>
                </el-table-column>
                <el-table-column label="操作" width="150" fixed="right">
                  <template #default="{ row }">
                    <el-button link type="primary" size="small" @click="openArchiveChunks(row.archiveId, row.title)">查看切块</el-button>
                    <el-popconfirm
                      :title="`确定删除「${row.title}」及其 ${row.chunkCount} 个切块？`"
                      confirm-button-text="删除"
                      cancel-button-text="取消"
                      width="260"
                      @confirm="removeArchive(row)"
                    >
                      <template #reference>
                        <el-button link type="danger" size="small">删除</el-button>
                      </template>
                    </el-popconfirm>
                  </template>
                </el-table-column>
              </el-table>
            </template>
          </el-card>
        </el-col>
      </el-row>

      <!-- ========== 新建 / 编辑类型 ========== -->
      <el-dialog v-model="typeDialogVisible" :title="typeForm.id ? '编辑类型' : '新建知识类型'" width="480px" :close-on-click-modal="false">
        <el-form label-position="top">
          <el-form-item label="类型名称" required>
            <el-input v-model="typeForm.name" maxlength="30" show-word-limit placeholder="例如：合同模板、产品手册、培训资料" @keyup.enter="submitType" />
            <div class="field-tip">名称唯一；同一类型下的文档切块都会带上该类型作为元信息</div>
          </el-form-item>
          <el-form-item label="类型描述">
            <el-input v-model="typeForm.description" type="textarea" :rows="3" maxlength="200" show-word-limit placeholder="说明该类型下适合放什么内容（可选）" />
          </el-form-item>
          <el-form-item label="资料等级" required>
            <el-radio-group v-model="typeForm.level">
              <el-radio-button v-for="l in levels" :key="l.code" :value="l.code">{{ l.code }} {{ l.label }}</el-radio-button>
            </el-radio-group>
            <div class="field-tip">
              等级从高到低：L1 绝密 → L2 机密 → L3 内部 → L4 公开。该类型下的全部文档继承此等级；修改等级后，其下所有文档切块立即按新等级参与检索与访问控制（不重新向量化）。各角色能访问哪些等级，在「角色管理 → 可访问文档等级」中勾选。
            </div>
          </el-form-item>
        </el-form>
        <template #footer>
          <el-button @click="typeDialogVisible = false">取消</el-button>
          <el-button type="primary" :loading="typeSubmitting" :disabled="!typeForm.name.trim() || !typeForm.level" @click="submitType">
            {{ typeForm.id ? '保存' : '创建' }}
          </el-button>
        </template>
      </el-dialog>

      <!-- ========== 添加内容：① 文档提取切块 → ② 确认切块入库 ========== -->
      <el-dialog
        v-model="addDialogVisible"
        :title="`添加内容到「${activeType?.name || ''}」`"
        width="780px"
        :close-on-click-modal="false"
        @closed="resetAddFlow"
      >
        <el-steps :active="addStep - 1" finish-status="success" align-center class="add-steps">
          <el-step title="文档提取切块" description="提取正文并按策略切块，仅预览不写入" />
          <el-step title="确认切块入库" description="核对切块与元信息，确认后向量化入库" />
        </el-steps>

        <!-- Step 1：文档提取与切块（不写入向量库） -->
        <el-form v-show="addStep === 1" label-position="top" class="extract-form">
          <el-alert
            v-if="extractError"
            type="error"
            :closable="false"
            show-icon
            class="extract-error"
            :title="`提取失败：${extractError}`"
          >
            <template #default>
              <div v-if="extractDetail" class="extract-detail">{{ extractDetail }}</div>
              <div>请确认文件格式受支持、文件未损坏且「文档提取切块」服务正常，或调整切块参数后重试</div>
            </template>
          </el-alert>
          <div v-if="extracting" class="extract-loading">
            <el-icon class="is-loading"><Loading /></el-icon>
            <span>
              {{ extractRetry ? '首次请求未成功，正在自动重试…' : `正在${addForm.mode === 'insert' ? '提取正文' : '提取并切块'}，请稍候…大文件可能需要几秒` }}
            </span>
          </div>

          <el-form-item label="内容来源">
            <el-radio-group v-model="addForm.source" @change="onSourceChange">
              <el-radio-button value="file">上传文件</el-radio-button>
              <el-radio-button value="text">粘贴文本</el-radio-button>
            </el-radio-group>
          </el-form-item>

          <template v-if="addForm.source === 'file'">
            <el-form-item label="选择文档">
              <el-upload
                ref="addUploadRef"
                class="upload-box"
                drag
                action="#"
                :auto-upload="false"
                :limit="1"
                accept=".pdf,.docx,.doc,.md,.markdown,.txt"
                :on-change="onAddFileChange"
                :on-exceed="onAddExceed"
              >
                <el-icon class="el-icon--upload"><UploadFilled /></el-icon>
                <div class="el-upload__text">将文件拖到此处，或<em>点击选择</em></div>
                <template #tip>
                  <div class="el-upload__tip">支持 PDF、DOCX、DOC、MD、TXT，单文件不超过 {{ docConfig.maxFileSizeMb || 20 }} MB</div>
                </template>
              </el-upload>
            </el-form-item>
          </template>

          <template v-else>
            <el-form-item label="文本内容" required>
              <el-input
                v-model="addForm.text"
                type="textarea"
                :rows="8"
                placeholder="粘贴要入库的文本内容，可短可长；长文本建议选择「切块后入库」"
              />
              <div class="field-tip">当前 {{ addForm.text.trim().length }} 字</div>
            </el-form-item>
          </template>

          <el-form-item label="提取与切块方式">
            <el-radio-group v-model="addForm.mode">
              <el-radio-button value="insert">只提取（整篇 1 块）</el-radio-button>
              <el-radio-button value="chunk">提取并切块</el-radio-button>
            </el-radio-group>
            <div class="field-tip">
              {{ addForm.mode === 'insert'
                ? '仅提取正文，把整篇内容作为 1 个切块参与预览；适合短文本、短段落，长篇文档建议「提取并切块」，否则可能超出向量模型 8192 token 上限'
                : '先按所选切片策略切分成多块并展示每块内容；每块保留块序号、原文偏移等溯源信息，检索更精准' }}
            </div>
          </el-form-item>

          <template v-if="addForm.mode === 'chunk'">
            <el-form-item label="切片方式">
              <el-radio-group v-model="addForm.strategy">
                <el-radio-button value="recursive_symbol">符号递归固定长度</el-radio-button>
                <el-radio-button value="overlap_window">滑动窗口重叠切片</el-radio-button>
              </el-radio-group>
              <div class="field-tip">
                {{ addForm.strategy === 'recursive_symbol'
                  ? '按「段落 → 换行 → 句末标点 → 逗号 → 空格 → 字符」由粗到细递归，优先在符号边界落块'
                  : '固定块长、步长 = 块长 − 重叠；相邻块严格共享 overlap 个字符，不依赖分隔符' }}
              </div>
            </el-form-item>
            <el-row :gutter="16">
              <el-col :span="12">
                <el-form-item label="切块长度 chunkSize（字符）">
                  <el-input-number v-model="addForm.chunkSize" :min="minChunkSize" :max="4000" :step="50" controls-position="right" style="width: 100%" />
                </el-form-item>
              </el-col>
              <el-col :span="12">
                <el-form-item label="重叠长度 chunkOverlap（字符）">
                  <el-input-number
                    v-model="addForm.chunkOverlap"
                    :min="0"
                    :max="Math.max(0, addForm.chunkSize - 1)"
                    :step="10"
                    controls-position="right"
                    style="width: 100%"
                  />
                </el-form-item>
              </el-col>
            </el-row>
            <div v-if="addForm.strategy === 'overlap_window'" class="field-tip chunk-tip">
              实际步长 {{ Math.max(1, addForm.chunkSize - addForm.chunkOverlap) }} 字符；重叠会在相邻块之间严格保留
            </div>
          </template>

          <div class="dialog-tip">
            <el-icon><InfoFilled /></el-icon>
            <span>本步骤只调用「文档提取切块」能力生成预览，<strong>不会写入向量库</strong>。点击下一步后逐块检查切块内容、调整等级与备注，确认无误再向量化入库。</span>
          </div>
        </el-form>

        <!-- Step 2：确认切块结果与入库元信息 -->
        <div v-if="addStep === 2 && preview" class="confirm-pane">
          <el-alert
            type="success"
            :closable="false"
            show-icon
            class="extract-done"
            :title="`提取完成，共 ${preview.chunks.length} 个切块（尚未入库）`"
            description="请逐块核对下方内容与入库元信息，确认无误后点击「确认无误，向量化入库」"
          />
          <el-alert
            v-if="preview.meta.warnings && preview.meta.warnings.length"
            type="warning"
            :closable="false"
            show-icon
            class="extract-warning"
            :title="`提取过程有 ${preview.meta.warnings.length} 条提示，请确认内容完整`"
          >
            <ul class="warning-list">
              <li v-for="(w, i) in preview.meta.warnings" :key="i">{{ w }}</li>
            </ul>
          </el-alert>

          <el-descriptions :column="2" border size="small" class="preview-desc">
            <el-descriptions-item label="所属类型">
              <el-tag size="small" effect="plain">{{ activeType?.name || '-' }}</el-tag>
            </el-descriptions-item>
            <el-descriptions-item label="来源">
              {{ preview.meta.fileName }}（{{ (preview.meta.fileType || '').toUpperCase() || '-' }}）
            </el-descriptions-item>
            <el-descriptions-item label="提取方式">{{ preview.meta.extractor || '—' }}</el-descriptions-item>
            <el-descriptions-item label="字符数 / 段落块">
              {{ preview.meta.charCount }} 字 / {{ preview.meta.blockCount }} 块
            </el-descriptions-item>
            <el-descriptions-item label="切块方式">{{ strategyLabel({ strategy: preview.meta.strategy }) }}</el-descriptions-item>
            <el-descriptions-item label="块长 / 重叠">
              {{ preview.meta.strategy === 'insert_only' ? '—' : `${preview.meta.chunkSize} / ${preview.meta.chunkOverlap}` }}
            </el-descriptions-item>
            <el-descriptions-item label="切块数">
              <span class="num-strong">{{ preview.chunks.length }}</span> 块
              <span v-if="previewEmptyCount" class="empty-hint">（含 {{ previewEmptyCount }} 个空白块，入库时自动跳过）</span>
            </el-descriptions-item>
            <el-descriptions-item label="提取耗时">{{ preview.meta.elapsedMs != null ? `${preview.meta.elapsedMs} ms` : '—' }}</el-descriptions-item>
          </el-descriptions>

          <div class="meta-title preview-head">
            <span>切块预览（{{ preview.chunks.length }} 块）</span>
            <span class="preview-tip">请逐块确认内容完整、无乱码后再入库；不满意可返回上一步调整参数重新切块</span>
          </div>
          <div class="chunk-list preview-list">
            <div v-for="c in preview.chunks" :key="c.index" class="chunk-item">
              <div class="chunk-meta">
                <el-tag size="small" type="primary" effect="plain">#{{ (c.index ?? 0) + 1 }}</el-tag>
                <span class="chunk-pos">位置 {{ c.start }}–{{ c.end }}</span>
                <span class="chunk-pos">{{ c.length }} 字</span>
                <el-tag v-if="!c.text || !c.text.trim()" size="small" type="warning" effect="plain">空白块 · 入库跳过</el-tag>
                <el-button
                  v-if="(c.text || '').length > previewLimit"
                  link
                  type="primary"
                  size="small"
                  @click="togglePreviewChunk(c.index)"
                >
                  {{ expandedChunks.has(c.index) ? '收起' : '展开全文' }}
                </el-button>
              </div>
              <div class="chunk-text">{{ previewText(c) }}</div>
            </div>
          </div>

          <el-form label-position="top" class="confirm-form">
            <el-form-item label="文档标题" required>
              <el-input
                v-model="addForm.title"
                maxlength="120"
                show-word-limit
                placeholder="默认使用文件名，可修改；同一类型下标题相同的文档重复入库会覆盖旧切块"
                @input="titleAuto = false"
              />
              <div v-if="titleConflict" class="field-tip warn-tip">
                该类型下已存在同名文档「{{ addForm.title.trim() }}」，确认入库后将覆盖其原有切块
              </div>
            </el-form-item>

            <el-form-item label="资料等级（继承所属知识类型）">
              <div class="level-inherit">
                <el-tag size="small" :type="levelTagType(activeType?.level)" effect="light">
                  {{ activeType?.level }} {{ levelLabel(activeType?.level) }}
                </el-tag>
                <span class="field-tip">
                  等级由知识类型统一设置，该类型下所有文档都继承此等级；如需调整，请在左侧「知识类型 → 编辑」中修改类型等级。
                </span>
              </div>
            </el-form-item>

            <el-form-item label="备注">
              <el-input
                v-model="addForm.remark"
                type="textarea"
                :rows="2"
                maxlength="500"
                show-word-limit
                placeholder="例如：2026 版制度、仅供内部查阅、来源部门…"
              />
            </el-form-item>
          </el-form>

          <div class="dialog-tip">
            <el-icon><InfoFilled /></el-icon>
            <span>确认后，以上 {{ preview.chunks.length }} 个切块将逐块向量化并写入「{{ activeType?.name || '-' }}」<strong>（{{ activeType?.level || 'L4' }} {{ levelLabel(activeType?.level || 'L4') }}）</strong>；每个切块携带类型、等级、备注等业务元信息，以及来源文件、块序号与偏移、切片策略、向量模型与维度、入库时间等溯源字段。</span>
          </div>
        </div>

        <template #footer>
          <template v-if="addStep === 1">
            <el-button @click="addDialogVisible = false">取消</el-button>
            <el-button type="primary" :loading="extracting" :disabled="extracting" @click="runExtract">
              {{ extracting ? '正在提取…' : (addForm.mode === 'insert' ? '提取内容，预览确认' : '提取并切块，预览确认') }}
            </el-button>
          </template>
          <template v-else>
            <el-button :disabled="submitting" @click="backToExtract">上一步：重新切块</el-button>
            <el-button type="primary" :loading="submitting" @click="confirmIndex">确认无误，向量化入库</el-button>
          </template>
        </template>
      </el-dialog>

      <!-- ========== 切块明细抽屉 ========== -->
      <el-drawer v-model="chunksDrawerVisible" :title="`切块明细 · ${chunksArchive?.title || ''}`" size="660px">
        <div v-if="chunksArchive" class="drawer-body">
          <el-descriptions :column="2" border size="small" class="drawer-desc">
            <el-descriptions-item label="所属类型">
              <el-tag size="small" effect="plain">{{ chunksArchive.category }}</el-tag>
            </el-descriptions-item>
            <el-descriptions-item label="资料等级">
              <el-tag size="small" :type="levelTagType(chunksArchive.level)" effect="light">
                {{ chunksArchive.level }} {{ chunksArchive.levelLabel }}
              </el-tag>
            </el-descriptions-item>
            <el-descriptions-item label="入库方式">{{ strategyLabel(chunksArchive) }}</el-descriptions-item>
            <el-descriptions-item label="块数 / 字符数">
              {{ chunksArchive.chunkCount }} 块 / {{ chunksArchive.charCount }} 字
            </el-descriptions-item>
            <el-descriptions-item label="块长 / 重叠">
              {{ chunksArchive.strategy === 'insert_only' ? '—' : `${chunksArchive.chunkSize} / ${chunksArchive.chunkOverlap}` }}
            </el-descriptions-item>
            <el-descriptions-item label="备注" :span="2">{{ chunksArchive.remark || '（无）' }}</el-descriptions-item>
            <el-descriptions-item label="档案 ID" :span="2">{{ chunksArchive.archiveId }}</el-descriptions-item>
            <el-descriptions-item label="模型 / 维度">
              {{ chunksArchive.model }} · {{ chunksArchive.dimension }} 维
            </el-descriptions-item>
            <el-descriptions-item label="入库时间">{{ formatTime(chunksArchive.createdAt) }}</el-descriptions-item>
          </el-descriptions>

          <div class="meta-title">切块明细（{{ archiveChunks.length }} 块）</div>
          <div v-if="chunksLoading" class="loading-box"><el-icon class="is-loading"><Loading /></el-icon> 加载中…</div>
          <el-empty v-else-if="!archiveChunks.length" :image-size="60" description="暂无切块" />
          <div v-else class="chunk-list">
            <div v-for="c in archiveChunks" :key="c.chunkId" class="chunk-item">
              <div class="chunk-meta">
                <el-tag size="small" type="primary" effect="plain">#{{ (c.index ?? 0) + 1 }}</el-tag>
                <span class="chunk-pos">位置 {{ c.start }}–{{ c.end }}</span>
                <span class="chunk-pos">{{ c.length }} 字</span>
                <span class="chunk-pos">{{ c.dimension }} 维</span>
                <el-tag size="small" :type="levelTagType(c.level)" effect="plain">{{ c.level }} {{ c.levelLabel }}</el-tag>
                <el-button link type="primary" size="small" @click="copyText(c.content || '')">复制</el-button>
              </div>
              <div class="chunk-text">{{ c.content }}</div>
              <div class="chunk-foot">
                <span>chunkId：{{ c.chunkId }}</span>
                <span>备注：{{ c.remark || '（无）' }}</span>
                <span>入库：{{ formatTime(c.createdAt) }}</span>
              </div>
            </div>
          </div>
        </div>
      </el-drawer>

      <!-- ========== 检索测试抽屉 ========== -->
      <el-drawer v-model="searchDrawerVisible" title="检索测试" size="660px">
        <div class="drawer-body">
          <el-alert type="info" :closable="false" show-icon class="search-alert">
            输入问题后会向量化检索知识库：先按 COSINE 取候选，再经重排模型（bge-reranker-v2-m3）精排；可限定只检索当前类型。得分低于阈值的片段会被过滤掉。
          </el-alert>
          <el-input
            v-model="searchForm.question"
            type="textarea"
            :rows="2"
            placeholder="例如：公司的年假和请假是怎么规定的"
            @keyup.ctrl.enter="runSearch"
          />
          <div class="search-params">
            <div class="param-row">
              <span class="inline-label">检索范围</span>
              <el-select v-model="searchForm.scope" size="small" style="width: 190px">
                <el-option :label="`仅当前类型（${activeType?.name || '-'}）`" value="type" />
                <el-option label="全部类型" value="all" />
              </el-select>
              <span class="inline-label">可访问密级</span>
              <el-select v-model="searchForm.clearance" size="small" style="width: 210px">
                <el-option v-for="l in levels" :key="l.code" :label="levelAccessLabel(l)" :value="l.code" />
              </el-select>
              <span class="inline-label">TopK</span>
              <el-input-number v-model="searchForm.topK" size="small" :min="1" :max="20" />
              <span class="inline-label">重排</span>
              <el-switch v-model="searchForm.rerank" size="small" />
              <span class="inline-label">阈值</span>
              <el-input-number
                v-model="searchForm.scoreThreshold"
                size="small"
                :min="0"
                :max="1"
                :step="0.05"
                :precision="2"
                style="width: 108px"
              />
            </div>
            <el-button type="primary" :loading="searchLoading" @click="runSearch">
              <el-icon><Search /></el-icon>&nbsp;开始检索
            </el-button>
          </div>
          <div class="field-tip search-tip">
            资料等级 L1 绝密（最高）→ L2 机密 → L3 内部 → L4 公开；检索只返回密级不高于「可访问密级」的切块，例如选 L2 可检索 L2/L3/L4，不会返回 L1。阈值仅对本次检索生效，全局默认阈值在页面右上角「检索阈值」中设置（当前 {{ Number(retrievalSettings.scoreThreshold).toFixed(2) }}）。
          </div>

          <template v-if="searchMeta">
            <div class="meta-title">
              检索结果（{{ searchResults.length }} 条）
              <span class="meta-threshold">阈值 {{ Number(searchMeta.scoreThreshold ?? searchForm.scoreThreshold).toFixed(2) }}</span>
              <span v-if="searchMeta.fallback" class="fallback-tip">{{ searchMeta.fallback }}</span>
            </div>
            <div v-for="(r, i) in searchResults" :key="r.chunkId" class="result-item">
              <div class="result-head">
                <el-tag size="small" type="success" effect="plain">#{{ i + 1 }} 得分 {{ Number(r.score).toFixed(4) }}</el-tag>
                <el-tag size="small" effect="plain">{{ r.category }}</el-tag>
                <el-tag size="small" :type="levelTagType(r.level)" effect="light">{{ r.level }} {{ r.levelLabel }}</el-tag>
                <span class="result-src">{{ r.title }} · 第 {{ (r.index ?? 0) + 1 }} 块</span>
              </div>
              <div class="chunk-text">{{ r.content }}</div>
              <div class="chunk-foot">
                <span>类型：{{ r.category }}</span>
                <span>等级：{{ r.level }} {{ r.levelLabel }}</span>
                <span>备注：{{ r.remark || '（无）' }}</span>
                <span>位置 {{ r.start }}–{{ r.end }}</span>
              </div>
            </div>
          </template>
        </div>
      </el-drawer>

      <!-- ========== 检索阈值设置弹窗 ========== -->
      <el-dialog v-model="thresholdDialogVisible" title="检索阈值设置" width="520px" append-to-body>
        <el-alert
          type="info"
          :closable="false"
          show-icon
          class="threshold-alert"
          title="检索得分低于阈值的片段会被过滤，不再返回给「检索测试」与「AI 智能客服」的引用知识；重排与非重排检索统一生效。"
        />
        <div class="threshold-row">
          <span class="inline-label">相似度阈值</span>
          <el-slider
            v-model="thresholdSlider"
            :min="0"
            :max="1"
            :step="0.01"
            class="threshold-slider"
          />
          <el-input-number
            v-model="thresholdForm.scoreThreshold"
            :min="0"
            :max="1"
            :step="0.01"
            :precision="2"
            size="small"
            controls-position="right"
            class="threshold-input"
          />
        </div>
        <div class="threshold-presets">
          <span class="field-tip">常用参考：</span>
          <el-button v-for="p in thresholdPresets" :key="p" size="small" round @click="thresholdForm.scoreThreshold = p">
            {{ p }}
          </el-button>
        </div>
        <div class="field-tip threshold-tip">
          当前全局阈值：<b>{{ Number(retrievalSettings.scoreThreshold).toFixed(2) }}</b>，默认值：{{ Number(retrievalSettings.defaultScoreThreshold).toFixed(2) }}。
          阈值越低召回越多但噪音更大，越高越精准但可能漏掉相关内容（重排得分一般在 0 ~ 1 之间）。
        </div>
        <template #footer>
          <el-button @click="resetThresholdDefault">恢复默认值</el-button>
          <el-button @click="thresholdDialogVisible = false">取消</el-button>
          <el-button type="primary" :loading="thresholdSaving" @click="saveThreshold">保存并生效</el-button>
        </template>
      </el-dialog>
    </template>
  </div>
</template>

<script setup>
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { useMenuStore } from '@/stores/menu'
import { docToolApi } from '@/api/docTool'
import { vectorStoreApi } from '@/api/vectorStore'

const router = useRouter()
const menuStore = useMenuStore()
const isAdmin = computed(() => menuStore.hasRole('ROLE_ADMIN') || menuStore.hasRole('ROLE_MANAGER'))

// ===== 资料等级（设置在各知识类型上，类型下文档继承；L1 最高 → L4 公开，默认 L4）=====
const levels = ref([
  { code: 'L1', label: '绝密', rank: 1 },
  { code: 'L2', label: '机密', rank: 2 },
  { code: 'L3', label: '内部', rank: 3 },
  { code: 'L4', label: '公开', rank: 4 }
])

// ===== 类型与文档 =====
const types = ref([])
const overview = ref({})
const activeTypeId = ref('')
const activeType = computed(() => types.value.find((t) => t.id === activeTypeId.value) || null)
const archives = ref([])
const loadingArchives = ref(false)

// ===== 添加内容：① 文档提取切块 → ② 确认入库 =====
const docConfig = ref({})
const defaultSeparators = ref(['\n\n', '\n', '。', '！', '？', '；', '，', '. ', '.', '! ', '?', '; ', ', ', ' ', ''])
const addDialogVisible = ref(false)
const addUploadRef = ref(null)
const addFile = ref(null)
const submitting = ref(false)
const extracting = ref(false)
const addStep = ref(1)
const preview = ref(null)
const previewLimit = 180
const extractError = ref('')
const extractDetail = ref('')
const extractRetry = ref(false)
const titleAuto = ref(true)
const expandedChunks = ref(new Set())
const addForm = reactive({
  source: 'file',
  mode: 'chunk',
  strategy: 'recursive_symbol',
  chunkSize: 500,
  chunkOverlap: 50,
  title: '',
  remark: '',
  text: ''
})

const minChunkSize = computed(() => docConfig.value.minChunkSize || 50)
const previewEmptyCount = computed(() =>
  preview.value ? preview.value.chunks.filter((c) => !c.text || !c.text.trim()).length : 0
)
const titleConflict = computed(
  () => !!preview.value && !!addForm.title.trim() && archives.value.some((a) => a.title === addForm.title.trim())
)

// 切块长度调小时同步收敛重叠长度，避免 overlap >= chunkSize
watch(
  () => addForm.chunkSize,
  (size) => {
    const max = Math.max(0, (Number(size) || 1) - 1)
    if (addForm.chunkOverlap > max) addForm.chunkOverlap = max
  }
)

// ===== 类型弹窗 =====
const typeDialogVisible = ref(false)
const typeSubmitting = ref(false)
const typeForm = reactive({ id: '', name: '', description: '', level: 'L4' })

// ===== 切块明细抽屉 =====
const chunksDrawerVisible = ref(false)
const chunksArchive = ref(null)
const archiveChunks = ref([])
const chunksLoading = ref(false)

// ===== 检索测试抽屉 =====
const searchDrawerVisible = ref(false)
const searchForm = reactive({ question: '', topK: 5, rerank: true, scope: 'type', clearance: 'L1', scoreThreshold: 0.35 })
const searchLoading = ref(false)
const searchResults = ref([])
const searchMeta = ref(null)

// ===== 检索阈值设置（全局，持久化） =====
const retrievalSettings = reactive({ scoreThreshold: 0.35, defaultScoreThreshold: 0.35, min: 0, max: 1 })
const thresholdDialogVisible = ref(false)
const thresholdSaving = ref(false)
const thresholdForm = reactive({ scoreThreshold: 0.35 })
const thresholdPresets = [0.2, 0.35, 0.5, 0.65]
// 滑块内部会产生 0.34999999 之类的浮点噪声，统一归整到两位小数
const thresholdSlider = computed({
  get: () => thresholdForm.scoreThreshold,
  set: (v) => { thresholdForm.scoreThreshold = Math.round(Number(v) * 100) / 100 }
})

function applyRetrievalSettings(data) {
  if (!data) return
  if (data.scoreThreshold != null) retrievalSettings.scoreThreshold = Number(data.scoreThreshold)
  if (data.defaultScoreThreshold != null) retrievalSettings.defaultScoreThreshold = Number(data.defaultScoreThreshold)
  searchForm.scoreThreshold = retrievalSettings.scoreThreshold
}

async function loadRetrievalSettings() {
  try {
    const res = await vectorStoreApi.retrievalSettings()
    applyRetrievalSettings(res.data)
  } catch (e) {
    // 拉取失败时使用配置默认值
  }
}

function openThresholdDialog() {
  thresholdForm.scoreThreshold = retrievalSettings.scoreThreshold
  thresholdDialogVisible.value = true
}

function resetThresholdDefault() {
  thresholdForm.scoreThreshold = retrievalSettings.defaultScoreThreshold
}

async function saveThreshold() {
  const value = Number(thresholdForm.scoreThreshold)
  if (Number.isNaN(value) || value < 0 || value > 1) {
    ElMessage.warning('检索阈值必须在 0 ~ 1 之间')
    return
  }
  thresholdSaving.value = true
  try {
    const res = await vectorStoreApi.updateRetrievalSettings({ scoreThreshold: Number(value.toFixed(4)) })
    applyRetrievalSettings(res.data)
    ElMessage.success(`检索阈值已更新为 ${retrievalSettings.scoreThreshold.toFixed(2)}，检索测试与 AI 客服引用即时生效`)
    thresholdDialogVisible.value = false
  } catch (e) {
    // 拦截器已提示
  } finally {
    thresholdSaving.value = false
  }
}

function formatTime(ts) {
  if (!ts) return '—'
  const d = new Date(ts)
  const p = (n) => String(n).padStart(2, '0')
  return `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())} ${p(d.getHours())}:${p(d.getMinutes())}`
}

function levelLabel(code) {
  return levels.value.find((l) => l.code === code)?.label || ''
}

function levelTagType(code) {
  return { L1: 'danger', L2: 'warning', L3: 'primary', L4: 'success' }[code] || 'info'
}

/** 下拉展示：L2 机密（可访问 L2–L4） */
function levelAccessLabel(l) {
  if (l.code === 'L4') return 'L4 公开（仅可访问 L4）'
  return `${l.code} ${l.label}（可访问 ${l.code}–L4）`
}

function strategyLabel(row) {
  if (!row) return '—'
  if (row.strategy === 'insert_only') return '直接插入'
  if (row.strategy === 'overlap_window') return '滑动窗口重叠'
  if (row.strategy === 'recursive_symbol') return '符号递归'
  return row.strategy || '—'
}

async function copyText(text) {
  try {
    await navigator.clipboard.writeText(text)
    ElMessage.success('已复制')
  } catch (e) {
    ElMessage.warning('复制失败，请手动选择文本')
  }
}

// ===== 数据加载 =====
async function loadTypes() {
  const res = await vectorStoreApi.listTypes()
  const d = res.data || {}
  types.value = d.types || []
  overview.value = {
    typeCount: d.typeCount,
    archiveCount: d.archiveCount,
    chunkCount: d.chunkCount
  }
  if (!types.value.some((t) => t.id === activeTypeId.value)) {
    activeTypeId.value = types.value[0]?.id || ''
  }
  await loadArchives()
}

async function loadArchives() {
  if (!activeTypeId.value) {
    archives.value = []
    return
  }
  loadingArchives.value = true
  try {
    const res = await vectorStoreApi.listArchives(activeTypeId.value)
    archives.value = res.data?.archives || []
  } finally {
    loadingArchives.value = false
  }
}

function selectType(id) {
  if (activeTypeId.value === id) return
  activeTypeId.value = id
  loadArchives()
}

// ===== 类型 CRUD =====
function openTypeDialog(t) {
  if (t) {
    Object.assign(typeForm, {
      id: t.id,
      name: t.name,
      description: t.description || '',
      level: t.level || 'L4'
    })
  } else {
    Object.assign(typeForm, { id: '', name: '', description: '', level: 'L4' })
  }
  typeDialogVisible.value = true
}

async function submitType() {
  const name = typeForm.name.trim()
  if (!name) {
    ElMessage.warning('请填写类型名称')
    return
  }
  if (!typeForm.level) {
    ElMessage.warning('请选择资料等级（L1–L4）')
    return
  }
  const levelHint = `（资料等级 ${typeForm.level} ${levelLabel(typeForm.level)}）`
  typeSubmitting.value = true
  try {
    if (typeForm.id) {
      const res = await vectorStoreApi.updateType(typeForm.id, {
        name,
        description: typeForm.description,
        level: typeForm.level
      })
      const renamed = res.data?.renamedChunks || 0
      const updatedChunks = res.data?.updatedChunks || 0
      const parts = []
      if (renamed > 0) parts.push(`同步刷新了 ${renamed} 个切块的类型名`)
      if (res.data?.levelChanged) parts.push(`${updatedChunks} 个切块已按新等级即时生效`)
      ElMessage.success('类型已更新' + levelHint + (parts.length ? '，' + parts.join('，') : ''))
    } else {
      const res = await vectorStoreApi.createType({ name, description: typeForm.description, level: typeForm.level })
      activeTypeId.value = res.data?.id || activeTypeId.value
      ElMessage.success(`已创建类型「${name}」${levelHint}，其下文档将继承该等级`)
    }
    typeDialogVisible.value = false
    await loadTypes()
    await loadArchives()
  } catch (e) {
    // 拦截器已提示
  } finally {
    typeSubmitting.value = false
  }
}

async function removeType(t) {
  try {
    const res = await vectorStoreApi.deleteType(t.id)
    const removedChunks = res.data?.removedChunks || 0
    ElMessage.success(`已删除类型「${t.name}」` + (removedChunks ? `，同时清理 ${removedChunks} 个切块` : ''))
    if (activeTypeId.value === t.id) {
      activeTypeId.value = ''
    }
    await loadTypes()
  } catch (e) {
    // 拦截器已提示
  }
}

// ===== 添加内容：① 文档提取切块 → ② 确认入库 =====
function clearExtractError() {
  extractError.value = ''
  extractDetail.value = ''
  extractRetry.value = false
}

function resetAddFlow() {
  addStep.value = 1
  preview.value = null
  expandedChunks.value = new Set()
  extracting.value = false
  submitting.value = false
  clearExtractError()
  titleAuto.value = true
  addFile.value = null
}

function openAddDialog() {
  if (!activeTypeId.value) {
    ElMessage.warning('请先选择或创建一个类型')
    return
  }
  resetAddFlow()
  addUploadRef.value?.clearFiles()
  Object.assign(addForm, {
    source: 'file',
    mode: 'chunk',
    strategy: 'recursive_symbol',
    chunkSize: docConfig.value.defaultChunkSize || 500,
    chunkOverlap: docConfig.value.defaultChunkOverlap || 50,
    title: '',
    remark: '',
    text: ''
  })
  addDialogVisible.value = true
}

function onAddFileChange(file) {
  addFile.value = file.raw || null
  // 标题仍为自动填充（未手动改过）时，跟随当前文件名
  if (!addForm.title.trim() || titleAuto.value) {
    addForm.title = file.name || ''
    titleAuto.value = true
  }
  clearExtractError()
}

function onSourceChange(source) {
  clearExtractError()
  if (titleAuto.value) {
    // 切换来源时重置自动标题：粘贴文本无默认标题，上传文件沿用已选文件名
    addForm.title = source === 'file' && addFile.value ? addFile.value.name || '' : ''
  }
}

function onAddExceed() {
  ElMessage.warning('一次只能添加一个文件，请先移除已选文件')
}

function normalizeChunks(chunks) {
  return (chunks || []).map((c) => ({
    index: c.index,
    start: c.start,
    end: c.end,
    length: c.length,
    text: c.text ?? ''
  }))
}

function togglePreviewChunk(index) {
  const next = new Set(expandedChunks.value)
  if (next.has(index)) next.delete(index)
  else next.add(index)
  expandedChunks.value = next
}

function previewText(c) {
  const text = c.text || ''
  if (expandedChunks.value.has(c.index) || text.length <= previewLimit) return text || '（空白切块，入库时自动跳过）'
  return `${text.slice(0, previewLimit)}…`
}

function backToExtract() {
  addStep.value = 1
  preview.value = null
  expandedChunks.value = new Set()
}

function softExtractError(message) {
  const err = new Error(message)
  err.soft = true
  return err
}

/** 把各类异常归一成可读提示，并标记是否值得自动重试 */
function extractErrorInfo(e) {
  if (e?.soft) {
    return { msg: e.message, retryable: false }
  }
  const status = e?.response?.status
  const data = e?.response?.data
  const backendMsg = data && typeof data === 'object' ? data.msg || data.message || '' : ''
  const rawMsg = e?.message || ''
  if (e?.code === 'ECONNABORTED' || /timeout/i.test(rawMsg)) {
    return { msg: '请求超时（文档提取服务响应过慢，可能主机资源紧张或文件过大）', retryable: true }
  }
  if (!e?.response) {
    return { msg: `无法连接文档提取服务（${rawMsg || '网络异常'}）`, retryable: true }
  }
  if (status === 401) return { msg: '登录已过期，请重新登录后再试', retryable: false }
  if (status === 403) return { msg: backendMsg || '当前账号无权限使用文档提取切块功能', retryable: false }
  if (status === 413) return { msg: backendMsg || '文件超过大小限制（单文件上限 20MB）', retryable: false }
  if (status === 400) return { msg: backendMsg || '提取参数或文件不合法', retryable: false }
  if (status === 502 || status === 503 || status === 504) {
    return { msg: backendMsg || `文档提取服务暂不可用（HTTP ${status}）`, retryable: true }
  }
  if (status >= 500) return { msg: backendMsg || `文档提取服务内部错误（HTTP ${status}）`, retryable: true }
  return { msg: backendMsg || rawMsg || `提取失败（HTTP ${status}）`, retryable: false }
}

/** 真正发起一次提取/切块请求（不写入向量库） */
async function performExtract() {
  let chunks = []
  let meta = {}

  if (addForm.mode === 'insert') {
    // 只提取：整篇作为 1 个切块
    let text = ''
    let fileType = 'txt'
    let extractor = '直接文本输入'
    let charCount = 0
    let warnings = []
    if (addForm.source === 'file') {
      const fd = new FormData()
      fd.append('file', addFile.value)
      fd.append('mode', 'extract_only')
      fd.append('normalize', true)
      fd.append('includeFullText', true)
      const r = await docToolApi.extractFile(fd)
      const d = r.data || {}
      text = (d.fullText || '').trim()
      fileType = d.fileType || ''
      extractor = d.extractor || ''
      charCount = d.charCount ?? text.length
      warnings = d.warnings || []
      if (!text) {
        throw softExtractError('未提取到文本内容（可能是扫描件/图片型 PDF），建议改用「提取并切块」或先做 OCR')
      }
    } else {
      text = addForm.text.trim()
      charCount = text.length
    }
    chunks = [{ index: 0, start: 0, end: text.length, length: text.length, text }]
    meta = {
      fileName: addForm.source === 'file' ? addFile.value.name : '粘贴文本',
      fileType,
      extractor,
      charCount,
      blockCount: 1,
      strategy: 'insert_only',
      chunkSize: null,
      chunkOverlap: null,
      warnings,
      elapsedMs: null
    }
  } else {
    // 提取并切块：调 document-tool 统一切片
    const params = {
      mode: 'extract_and_chunk',
      strategy: addForm.strategy,
      chunkSize: addForm.chunkSize,
      chunkOverlap: addForm.chunkOverlap,
      normalize: true
    }
    let data
    if (addForm.source === 'file') {
      const fd = new FormData()
      fd.append('file', addFile.value)
      Object.entries(params).forEach(([k, v]) => fd.append(k, v))
      defaultSeparators.value.forEach((sep) => fd.append('separators', sep))
      const r = await docToolApi.extractFile(fd)
      data = r.data || {}
    } else {
      const r = await docToolApi.splitText({
        text: addForm.text.trim(),
        ...params,
        separators: defaultSeparators.value,
        includeFullText: false
      })
      data = r.data || {}
    }
    chunks = normalizeChunks(data.chunks)
    if (!chunks.length) {
      throw softExtractError('未生成任何切块，请调整切块长度或改用「只提取（整篇 1 块）」')
    }
    meta = {
      fileName: addForm.source === 'file' ? addFile.value.name : '粘贴文本',
      fileType: addForm.source === 'text' ? 'txt' : data.fileType || '',
      extractor: data.extractor || '',
      charCount: data.charCount ?? 0,
      blockCount: data.blockCount ?? 1,
      strategy: data.strategy,
      chunkSize: data.chunkSize,
      chunkOverlap: data.chunkOverlap,
      warnings: data.warnings || [],
      elapsedMs: data.elapsedMs
    }
  }

  return { chunks, meta }
}

/**
 * 第一步：调用 document-tool 做文档提取与切块，仅生成预览，不写入向量库。
 * 遇到网络抖动 / 502-504 等瞬时故障自动重试一次，仍失败则把原因和诊断信息展示在弹窗内。
 */
async function runExtract() {
  if (extracting.value) return
  if (!activeTypeId.value) {
    ElMessage.warning('请先选择或创建一个类型')
    return
  }
  clearExtractError()
  if (addForm.source === 'file' && !addFile.value) {
    ElMessage.warning('请先选择文件')
    return
  }
  if (addForm.source === 'text' && !addForm.text.trim()) {
    ElMessage.warning('请先粘贴文本内容')
    return
  }

  extracting.value = true
  try {
    let result = null
    let attempt = 0
    for (;;) {
      try {
        result = await performExtract()
        break
      } catch (err) {
        const info = extractErrorInfo(err)
        attempt += 1
        if (info.retryable && attempt < 2) {
          extractRetry.value = true
          await new Promise((resolve) => setTimeout(resolve, 600))
          continue
        }
        const wrapped = new Error(info.msg)
        wrapped.userMsg = info.msg
        wrapped.rawError = err
        throw wrapped
      }
    }

    preview.value = result
    expandedChunks.value = new Set()
    addStep.value = 2
  } catch (e) {
    const msg = e?.userMsg || e?.message || '文档提取失败，请稍后重试'
    extractError.value = msg
    const fileDesc =
      addForm.source === 'file' && addFile.value
        ? `${addFile.value.name}（${Math.max(1, Math.round((addFile.value.size || 0) / 1024))} KB）`
        : '粘贴文本'
    const raw = e?.rawError
    const statusPart = raw?.response?.status
      ? `，HTTP ${raw.response.status}`
      : raw?.code
        ? `，${raw.code}`
        : ''
    extractDetail.value =
      `诊断信息：来源 ${fileDesc}；方式 ${addForm.mode === 'insert' ? '只提取' : '提取并切块'}；` +
      `接口 ${addForm.source === 'file' ? 'POST /doc-tool/api/extract' : 'POST /doc-tool/api/extract/text'}${statusPart}；` +
      `时间 ${new Date().toLocaleTimeString()}`
    // 有响应体时请求拦截器已弹过 toast，这里仅对无响应（网络/超时/JS 异常）补提示
    if (!raw?.response) {
      ElMessage.error(`提取失败：${msg}`)
    }
  } finally {
    extracting.value = false
    extractRetry.value = false
  }
}

/**
 * 第二步：确认切块无误后，才调用 /api/knowledge/index 向量化入库。
 */
async function confirmIndex() {
  if (!activeTypeId.value) return
  if (!preview.value || !preview.value.chunks.length) {
    ElMessage.warning('请先完成文档提取与切块')
    addStep.value = 1
    return
  }
  const title = addForm.title.trim()
  if (!title) {
    ElMessage.warning('请填写文档标题')
    return
  }

  submitting.value = true
  try {
    const m = preview.value.meta
    const res = await vectorStoreApi.index({
      typeId: activeTypeId.value,
      title,
      remark: addForm.remark,
      fileType: m.fileType,
      strategy: m.strategy,
      chunkSize: m.chunkSize,
      chunkOverlap: m.chunkOverlap,
      chunks: preview.value.chunks.map((c) => ({
        index: c.index,
        start: c.start,
        end: c.end,
        length: c.length,
        text: c.text
      }))
    })
    const d = res.data
    addDialogVisible.value = false
    ElMessage.success(
      `已写入「${activeType.value?.name}」：${d.indexed} 个切块（${d.model} · ${d.dimension} 维，等级 ${d.level}）` +
      (d.skipped ? `，跳过 ${d.skipped} 个空块` : '')
    )
    await loadTypes()
    await openArchiveChunks(d.archiveId, title)
  } catch (e) {
    // 拦截器已提示；保留在确认步骤，可返回重新切块
  } finally {
    submitting.value = false
  }
}

// ===== 文档操作 =====
async function openArchiveChunks(archiveId, title) {
  const found = archives.value.find((a) => a.archiveId === archiveId)
  chunksArchive.value = found || { archiveId, title: title || archiveId }
  chunksDrawerVisible.value = true
  chunksLoading.value = true
  archiveChunks.value = []
  try {
    const res = await vectorStoreApi.chunksOf(archiveId)
    archiveChunks.value = res.data?.chunks || []
  } catch (e) {
    // 拦截器已提示
  } finally {
    chunksLoading.value = false
  }
}

async function removeArchive(row) {
  try {
    const res = await vectorStoreApi.remove(row.archiveId)
    ElMessage.success(`已删除「${row.title}」及其 ${res.data?.removed ?? row.chunkCount} 个切块`)
    if (chunksArchive.value?.archiveId === row.archiveId) {
      chunksDrawerVisible.value = false
    }
    await loadTypes()
  } catch (e) {
    // 拦截器已提示
  }
}

// ===== 检索测试 =====
function openSearchDrawer() {
  searchResults.value = []
  searchMeta.value = null
  searchForm.scoreThreshold = retrievalSettings.scoreThreshold
  searchDrawerVisible.value = true
}

async function runSearch() {
  if (!searchForm.question.trim()) {
    ElMessage.warning('请输入检索问题')
    return
  }
  searchLoading.value = true
  try {
    const payload = {
      question: searchForm.question.trim(),
      topK: searchForm.topK,
      rerank: searchForm.rerank,
      clearance: searchForm.clearance,
      scoreThreshold: searchForm.scoreThreshold
    }
    if (searchForm.scope === 'type' && activeTypeId.value) {
      payload.typeId = activeTypeId.value
    }
    const res = await vectorStoreApi.search(payload)
    searchResults.value = res.data?.results || []
    searchMeta.value = res.data || {}
  } catch (e) {
    // 拦截器已提示
  } finally {
    searchLoading.value = false
  }
}

onMounted(async () => {
  if (!isAdmin.value) return
  // 首屏配置请求互不依赖，并行发起以缩短加载时间；任一失败使用本地默认值
  await Promise.all([
    docToolApi.getConfig().then((res) => {
      docConfig.value = res.data || {}
      if (Array.isArray(docConfig.value.defaultSeparators) && docConfig.value.defaultSeparators.length) {
        defaultSeparators.value = docConfig.value.defaultSeparators
      }
    }).catch(() => {
      // document-tool 未就绪时使用本地默认参数
    }),
    vectorStoreApi.getConfig().then((res) => {
      if (Array.isArray(res.data?.levels) && res.data.levels.length) {
        levels.value = res.data.levels
      }
      if (res.data?.scoreThreshold != null) {
        retrievalSettings.scoreThreshold = Number(res.data.scoreThreshold)
        searchForm.scoreThreshold = retrievalSettings.scoreThreshold
      }
      if (res.data?.defaultScoreThreshold != null) {
        retrievalSettings.defaultScoreThreshold = Number(res.data.defaultScoreThreshold)
      }
    }).catch(() => {
      // 配置拉取失败时使用本地默认等级 L1–L4
    }),
    loadRetrievalSettings()
  ])
  try {
    await loadTypes()
  } catch (e) {
    // 拦截器已提示
  }
})
</script>

<style scoped>
.rag-page {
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

.head-right {
  display: flex;
  flex-direction: column;
  align-items: flex-end;
  gap: 8px;
  white-space: nowrap;
}

.overview-stat {
  font-size: 12px;
  color: var(--app-text-secondary);
}

.panel {
  min-height: 640px;
}

.card-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}

.header-actions {
  display: flex;
  align-items: center;
  gap: 8px;
}

.type-list {
  max-height: 600px;
  overflow-y: auto;
  padding-right: 2px;
}

.type-item {
  display: flex;
  align-items: flex-start;
  gap: 8px;
  border: 1px solid var(--app-border);
  border-radius: 8px;
  padding: 12px;
  margin-bottom: 10px;
  cursor: pointer;
  transition: all 0.15s;
  background: #fff;
}

.type-item:hover {
  border-color: var(--el-color-primary-light-5);
}

.type-item.active {
  border-color: var(--el-color-primary);
  background: var(--el-color-primary-light-9);
}

.type-main {
  flex: 1;
  min-width: 0;
}

.type-name {
  display: flex;
  align-items: center;
  gap: 6px;
  margin-bottom: 4px;
}

.name-text {
  font-size: 14px;
  font-weight: 600;
  color: var(--app-text);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.type-desc {
  font-size: 12px;
  color: #909399;
  margin-bottom: 6px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.type-stats {
  font-size: 12px;
  color: var(--app-text-secondary);
}

.type-stats .dot {
  margin: 0 4px;
  color: #c0c4cc;
}

.type-level-tag {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px;
  margin-top: 6px;
}

.type-level-tip {
  font-size: 11px;
  color: var(--app-text-secondary);
}

.level-inherit {
  display: flex;
  align-items: flex-start;
  flex-wrap: wrap;
  gap: 8px;
}

.level-inherit .field-tip {
  margin-top: 0;
  flex: 1 1 240px;
}

.type-ops {
  display: flex;
  flex-direction: column;
  align-items: flex-end;
  gap: 2px;
  flex-shrink: 0;
}

.type-ops .el-button + .el-button {
  margin-left: 0;
}

.type-banner {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
  padding: 10px 12px;
  margin-bottom: 12px;
  border-radius: 6px;
  background: #fafafa;
  border: 1px solid var(--app-border);
}

.banner-left {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
}

.banner-desc {
  font-size: 13px;
  color: var(--app-text-secondary);
}

.banner-tip {
  font-size: 12px;
  color: #909399;
}

.archive-table {
  width: 100%;
}

.title-link {
  font-weight: 600;
  max-width: 100%;
  justify-content: flex-start;
}

.title-link :deep(span) {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.sub-line {
  font-size: 11px;
  color: #a8abb2;
  line-height: 1.5;
}

.num-strong {
  font-weight: 600;
  font-size: 14px;
  color: var(--el-color-primary);
}

.field-tip {
  margin-top: 4px;
  font-size: 12px;
  color: #909399;
  line-height: 1.5;
}

.chunk-tip {
  margin: -6px 0 12px;
}

.upload-box :deep(.el-upload-dragger) {
  padding: 18px 10px;
  margin-bottom: 12px;
}

.dialog-tip {
  display: flex;
  align-items: flex-start;
  gap: 6px;
  font-size: 12px;
  line-height: 1.6;
  color: var(--app-text-secondary);
  background: #fafafa;
  border: 1px dashed var(--app-border);
  border-radius: 6px;
  padding: 10px 12px;
}

.add-steps {
  margin: 0 0 18px;
}

.extract-form {
  margin-top: 4px;
}

.confirm-pane {
  margin-top: 4px;
}

.extract-error {
  margin-bottom: 12px;
}

.extract-detail {
  margin: 4px 0 6px;
  padding: 6px 8px;
  font-size: 12px;
  line-height: 1.6;
  color: var(--el-color-danger);
  background: var(--el-color-danger-light-9);
  border-radius: 4px;
  word-break: break-all;
}

.extract-done {
  margin-bottom: 12px;
}

.extract-loading {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 12px;
  padding: 8px 12px;
  font-size: 13px;
  color: var(--el-color-primary);
  background: var(--el-color-primary-light-9);
  border: 1px solid var(--el-color-primary-light-7);
  border-radius: 6px;
}

.extract-warning {
  margin-bottom: 12px;
}

.warning-list {
  margin: 4px 0 0;
  padding-left: 18px;
  font-size: 12px;
  line-height: 1.7;
}

.preview-desc {
  margin-bottom: 12px;
}

.preview-head {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
}

.preview-tip {
  font-size: 12px;
  font-weight: 400;
  color: #909399;
}

.preview-list {
  max-height: 260px;
  margin-bottom: 14px;
}

.empty-hint {
  font-size: 12px;
  color: #e6a23c;
}

.confirm-form {
  margin-top: 4px;
}

.warn-tip {
  color: #e6a23c;
}

.dialog-tip .el-icon {
  margin-top: 2px;
  color: var(--el-color-primary);
}

.drawer-body {
  padding-right: 4px;
}

.drawer-desc {
  margin-bottom: 14px;
}

.meta-title {
  font-size: 13px;
  font-weight: 600;
  margin: 6px 0 10px;
}

.fallback-tip {
  margin-left: 8px;
  font-size: 12px;
  font-weight: 400;
  color: #e6a23c;
}

.loading-box {
  display: flex;
  align-items: center;
  gap: 6px;
  font-size: 13px;
  color: var(--app-text-secondary);
  padding: 12px 0;
}

.chunk-list {
  max-height: calc(100vh - 320px);
  overflow-y: auto;
  padding-right: 4px;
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

.chunk-foot {
  display: flex;
  flex-wrap: wrap;
  gap: 4px 14px;
  margin-top: 8px;
  font-size: 11px;
  color: #a8abb2;
  word-break: break-all;
}

.search-tip {
  margin: 0 0 8px;
}

.search-alert {
  margin-bottom: 12px;
}

.search-params {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
  margin: 12px 0 4px;
}

.param-row {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}

.inline-label {
  font-size: 13px;
  color: var(--app-text-secondary);
  white-space: nowrap;
}

.result-item {
  border: 1px solid var(--app-border);
  border-radius: 6px;
  padding: 10px 12px;
  margin-bottom: 10px;
  background: #fff;
}

.result-head {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 6px;
  flex-wrap: wrap;
}

.result-src {
  font-size: 12px;
  color: #909399;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  max-width: 260px;
}

.threshold-btn {
  font-variant-numeric: tabular-nums;
}

.meta-threshold {
  margin-left: 8px;
  font-size: 12px;
  font-weight: 400;
  color: #409eff;
}

.threshold-alert {
  margin-bottom: 16px;
}

.threshold-row {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 4px 4px 0;
}

.threshold-slider {
  flex: 1;
}

.threshold-input {
  width: 108px;
  flex-shrink: 0;
}

.threshold-presets {
  display: flex;
  align-items: center;
  gap: 8px;
  margin: 4px 0 12px;
  flex-wrap: wrap;
}

.threshold-tip {
  line-height: 1.7;
}
</style>
