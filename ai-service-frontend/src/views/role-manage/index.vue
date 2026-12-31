<template>
  <div class="role-manage-page">
    <el-card shadow="never">
      <template #header>
        <div class="card-header">
          <div class="card-title">
            <el-icon><UserFilled /></el-icon>
            <span>角色管理</span>
          </div>
          <el-button v-permission="'role:add'" type="primary" size="small" :icon="Plus" @click="openDialog()">新增角色</el-button>
        </div>
      </template>

      <div class="search-bar">
        <el-input v-model="keyword" placeholder="搜索角色名称 / 角色编码" clearable :prefix-icon="Search" style="width: 280px" />
        <el-button :icon="Refresh" @click="loadAll">刷新</el-button>
      </div>

      <el-table :data="filteredRoles" stripe v-loading="loading">
        <el-table-column label="角色名称" min-width="150">
          <template #default="{ row }">
            <span class="role-name">{{ row.roleName }}</span>
            <el-tag size="small" :type="row.builtin ? 'info' : 'success'" effect="plain" class="ml6">{{ row.builtin ? '内置' : '自定义' }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="roleCode" label="角色编码" min-width="190">
          <template #default="{ row }"><code class="code-text">{{ row.roleCode }}</code></template>
        </el-table-column>
        <el-table-column prop="description" label="描述" min-width="180" show-overflow-tooltip>
          <template #default="{ row }">{{ row.description || '-' }}</template>
        </el-table-column>
        <el-table-column label="数据范围" width="100">
          <template #default="{ row }">{{ Number(row.dataScope) === 1 ? '全部数据' : '仅本人' }}</template>
        </el-table-column>
        <el-table-column label="可访问文档等级" min-width="190">
          <template #default="{ row }">
            <div class="doc-level-tags">
              <el-tag
                v-for="code in levelsOfRole(row)"
                :key="code"
                size="small"
                :type="docTagType(code)"
                effect="light"
              >{{ code }} {{ docLabel(code) }}</el-tag>
            </div>
          </template>
        </el-table-column>
        <el-table-column label="菜单权限" width="100">
          <template #default="{ row }">
            {{ row.roleCode === 'ROLE_ADMIN' ? '全部权限' : `${(row.permIds || []).length} 项` }}
          </template>
        </el-table-column>
        <el-table-column label="用户数" width="80">
          <template #default="{ row }">{{ row.userCount ?? 0 }}</template>
        </el-table-column>
        <el-table-column label="状态" width="80">
          <template #default="{ row }">
            <el-tag :type="row.status === 0 ? 'success' : 'danger'" size="small">{{ row.status === 0 ? '正常' : '停用' }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column v-if="canEdit || canDelete" label="操作" width="130" fixed="right">
          <template #default="{ row }">
            <el-tooltip
              v-if="row.roleCode === 'ROLE_ADMIN'"
              content="超级管理员固定拥有全部启用权限与 L1 文档密级，不可修改"
              placement="top"
            >
              <span><el-button link type="info" size="small" disabled>编辑</el-button></span>
            </el-tooltip>
            <el-button v-else v-permission="'role:edit'" link type="primary" size="small" @click="openDialog(row)">编辑</el-button>
            <el-tooltip v-if="row.roleCode === 'ROLE_ADMIN' || row.builtin" content="内置角色不可删除" placement="top">
              <span><el-button link type="info" size="small" disabled>删除</el-button></span>
            </el-tooltip>
            <el-button v-else v-permission="'role:delete'" link type="danger" size="small" @click="removeRole(row)">删除</el-button>
          </template>
        </el-table-column>
      </el-table>

      <div class="page-tips">
        <div><el-icon><InfoFilled /></el-icon> 角色用于控制菜单权限与 <b>可访问文档等级</b>：勾选该角色在 AI 智能客服中可检索的资料等级（可多选，如仅 L3、L4）。资料等级在「内部工具 → RAG 知识管理 → 编辑知识类型」中设置（L1 绝密 → L2 机密 → L3 内部 → L4 公开），该类型下的全部文档继承此等级；检索时只返回等级被勾选的切块。</div>
        <div><el-icon><InfoFilled /></el-icon> 超级管理员固定可访问全部等级（L1~L4），不可修改；某个知识类型的资料等级可在「RAG 知识管理 → 编辑类型 → 资料等级」中调整，修改后其下所有文档切块即时按新等级参与访问控制。</div>
        <div><el-icon><WarningFilled /></el-icon> 人工客服工作台、内部工具（文档切块 / RAG 知识库）、系统设置为<b>角色专属权限</b>，只能由对应内置角色使用，不能分配给其它角色或自定义角色。</div>
        <div><el-icon><InfoFilled /></el-icon> 保存后对已登录用户下次刷新 / 进入页面时生效；新注册或管理员新增用户未指定角色时使用的角色，可在「系统设置」中统一配置。</div>
      </div>
    </el-card>

    <!-- 新增 / 编辑角色 -->
    <el-dialog
      v-model="dialog.visible"
      :title="dialog.editing ? `编辑角色：${dialog.form.roleName || ''}` : '新增角色'"
      width="720px"
      append-to-body
      destroy-on-close
      @opened="applyCheckedPerms"
    >
      <el-form ref="formRef" :model="dialog.form" :rules="rules" label-width="110px">
        <el-row :gutter="16">
          <el-col :span="12">
            <el-form-item label="角色名称" prop="roleName">
              <el-input v-model="dialog.form.roleName" maxlength="30" show-word-limit placeholder="如：文档审核员" />
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="角色编码" prop="roleCode">
              <el-input
                v-model="dialog.form.roleCode"
                :disabled="dialog.editing"
                maxlength="35"
                placeholder="ROLE_XXX（大写字母/数字/下划线）"
                @input="onRoleCodeInput"
              />
            </el-form-item>
          </el-col>
        </el-row>
        <el-form-item label="角色描述" prop="description">
          <el-input v-model="dialog.form.description" type="textarea" :rows="2" maxlength="200" show-word-limit placeholder="选填，说明该角色的职责范围" />
        </el-form-item>
        <el-row :gutter="16">
          <el-col :span="12">
            <el-form-item label="数据范围" prop="dataScope">
              <el-select v-model="dialog.form.dataScope" style="width: 100%">
                <el-option :value="4" label="仅本人数据" />
                <el-option :value="1" label="全部数据（用户列表可见全部用户）" />
              </el-select>
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="角色状态" prop="status">
              <el-switch
                v-model="dialog.form.status"
                :active-value="0"
                :inactive-value="1"
                active-text="正常"
                inactive-text="停用"
                :disabled="dialog.editing && (dialog.builtin || dialog.form.roleCode === 'ROLE_ADMIN')"
              />
            </el-form-item>
          </el-col>
        </el-row>
        <el-form-item label="可访问文档等级" prop="docLevels">
          <div class="doc-level-box">
            <el-checkbox-group v-model="dialog.form.docLevels" class="doc-level-group">
              <el-checkbox-button v-for="l in docLevels" :key="l.code" :value="l.code">
                {{ l.code }} {{ l.label }}
              </el-checkbox-button>
            </el-checkbox-group>
            <div class="doc-level-quick">
              <el-button link type="primary" size="small" @click="setAllLevels">全选</el-button>
              <el-button link type="primary" size="small" @click="setLevels(['L4'])">仅公开</el-button>
              <el-button link type="primary" size="small" @click="clearLevels">清空</el-button>
            </div>
          </div>
          <div class="field-tip">{{ docLevelTip }}</div>
        </el-form-item>
        <el-form-item label="菜单权限" prop="permIds">
          <div class="perm-panel">
            <div class="perm-panel-head">
              <span>勾选该角色可访问的菜单与按钮（已勾选 {{ dialog.form.permIds.length }} 项）</span>
              <div v-if="canUseExclusive" class="perm-quick">
                <el-button link type="primary" size="small" @click="checkAllPerms">全选可用</el-button>
                <el-button link type="primary" size="small" @click="clearPerms">清空</el-button>
              </div>
            </div>
            <div class="perm-tree-wrap">
              <el-tree
                ref="permTreeRef"
                :data="permTree"
                node-key="id"
                show-checkbox
                check-strictly
                default-expand-all
                :props="treeProps"
                @check="onPermCheck"
              >
                <template #default="{ data }">
                  <span class="perm-node">
                    <span class="perm-name">{{ data.permName }}</span>
                    <el-tag v-if="data.type === 'B'" size="small" type="info" effect="plain">按钮</el-tag>
                    <span v-if="data.permCode" class="perm-code">{{ data.permCode }}</span>
                    <el-tag
                      v-if="data.exclusiveRoles && data.exclusiveRoles.length"
                      size="small"
                      type="warning"
                      effect="light"
                    >专属：{{ data.exclusiveRoles.map(roleLabel).join(' / ') }}</el-tag>
                  </span>
                </template>
              </el-tree>
            </div>
            <div class="field-tip">菜单与按钮独立勾选；分组节点无需勾选（菜单接口会自动补齐）。角色专属权限仅对应内置角色可用，其它角色不可分配。</div>
          </div>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialog.visible = false">取消</el-button>
        <el-button type="primary" :loading="dialog.saving" @click="submit">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import { computed, nextTick, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Plus, Search, Refresh, InfoFilled, WarningFilled, UserFilled } from '@element-plus/icons-vue'
import { userManageApi } from '@/api/userManage'
import { useMenuStore } from '@/stores/menu'

const menuStore = useMenuStore()
const canEdit = computed(() => menuStore.hasPermission('role:edit'))
const canDelete = computed(() => menuStore.hasPermission('role:delete'))

const loading = ref(false)
const keyword = ref('')
const roles = ref([])
const permTree = ref([])

const docLevels = [
  { code: 'L1', label: '绝密' },
  { code: 'L2', label: '机密' },
  { code: 'L3', label: '内部' },
  { code: 'L4', label: '公开' }
]
const allDocLevelCodes = docLevels.map((l) => l.code)
const roleCodeNames = {
  ROLE_ADMIN: '超级管理员',
  ROLE_MANAGER: '管理员',
  ROLE_CUSTOMER_SERVICE: '客服',
  ROLE_USER: '普通用户',
  ROLE_HUMAN_AGENT: '人工客服'
}

function docLabel(code) {
  return docLevels.find((l) => l.code === code)?.label || ''
}
function docTagType(code) {
  return { L1: 'danger', L2: 'warning', L3: 'primary', L4: 'success' }[code] || 'info'
}
/** 角色可访问等级集合：优先 docLevels；旧数据只有 docLevel（最高密级）时按层级展开兼容 */
function levelsOfRole(row) {
  const list = Array.isArray(row?.docLevels) ? row.docLevels.filter((c) => allDocLevelCodes.includes(c)) : []
  if (list.length) return list
  const legacy = row?.docLevel || 'L4'
  const start = allDocLevelCodes.indexOf(legacy)
  return start >= 0 ? allDocLevelCodes.slice(start) : ['L4']
}
function roleLabel(code) {
  return roleCodeNames[code] || code
}

const filteredRoles = computed(() => {
  const kw = keyword.value.trim().toLowerCase()
  if (!kw) return roles.value
  return roles.value.filter(
    (r) => (r.roleName || '').toLowerCase().includes(kw) || (r.roleCode || '').toLowerCase().includes(kw)
  )
})

// ---------------- 加载 ----------------
async function loadAll() {
  loading.value = true
  try {
    const [roleRes, permRes] = await Promise.all([userManageApi.roles(), userManageApi.permissionTree().catch(() => null)])
    roles.value = Array.isArray(roleRes?.data) ? roleRes.data : []
    if (permRes && Array.isArray(permRes.data)) {
      permTree.value = permRes.data
    }
  } finally {
    loading.value = false
  }
}

// ---------------- 弹窗表单 ----------------
const formRef = ref()
const permTreeRef = ref()
const dialog = reactive({
  visible: false,
  editing: false,
  builtin: false,
  saving: false,
  form: {
    roleId: null,
    roleCode: '',
    roleName: '',
    description: '',
    dataScope: 4,
    status: 0,
    docLevels: ['L4'],
    permIds: []
  }
})

const rules = {
  docLevels: [
    {
      validator: (rule, value, callback) => {
        if (!Array.isArray(value) || !value.length) {
          callback(new Error('请至少选择一个可访问文档等级'))
        } else {
          callback()
        }
      },
      trigger: 'change'
    }
  ],
  roleName: [
    { required: true, message: '请输入角色名称', trigger: 'blur' },
    { max: 30, message: '角色名称不能超过 30 个字符', trigger: 'blur' }
  ],
  roleCode: [
    { required: true, message: '请输入角色编码', trigger: 'blur' },
    {
      validator: (rule, value, callback) => {
        if (!/^ROLE_[A-Z0-9_]{2,30}$/.test((value || '').toUpperCase())) {
          callback(new Error('需以 ROLE_ 开头，后接 2~30 位大写字母、数字或下划线'))
        } else {
          callback()
        }
      },
      trigger: 'blur'
    }
  ]
}

const docLevelTip = computed(() => {
  const picked = docLevels.filter((l) => dialog.form.docLevels.includes(l.code))
  if (!picked.length) {
    return '未选择任何等级：该角色在 AI 智能客服中将检索不到任何知识库资料。'
  }
  const names = picked.map((l) => `${l.code} ${l.label}`).join('、')
  return `当前可访问：${names}（共 ${picked.length} 个等级）。AI 智能客服检索时只返回等级被勾选的资料切块；文档等级在「RAG 知识管理」中按 L1~L4 设置。`
})

function setAllLevels() {
  dialog.form.docLevels = [...allDocLevelCodes]
}
function setLevels(codes) {
  dialog.form.docLevels = [...codes]
}
function clearLevels() {
  dialog.form.docLevels = []
}

/** 当前编辑/新建的角色能否使用「角色专属权限」：仅当角色编码命中专属白名单时可用 */
function canUseExclusive(roles) {
  if (!roles || !roles.length) return false
  const code = (dialog.editing ? dialog.form.roleCode : dialog.form.roleCode).toUpperCase()
  return roles.includes(code)
}

function isNodeDisabled(data) {
  if (!data.parentId || Number(data.parentId) === 0) return true // 分组节点不可勾选
  if (data.exclusiveRoles && data.exclusiveRoles.length) {
    return !canUseExclusive(data.exclusiveRoles)
  }
  return false
}

const treeProps = computed(() => ({
  label: 'permName',
  children: 'children',
  disabled: (data) => isNodeDisabled(data)
}))

function onRoleCodeInput(val) {
  dialog.form.roleCode = (val || '').toUpperCase().replace(/[^A-Z0-9_]/g, '')
}

function openDialog(row) {
  if (row) {
    dialog.editing = true
    dialog.builtin = !!row.builtin
    Object.assign(dialog.form, {
      roleId: row.roleId,
      roleCode: row.roleCode,
      roleName: row.roleName,
      description: row.description || '',
      dataScope: Number(row.dataScope) === 1 ? 1 : 4,
      status: row.status === 1 ? 1 : 0,
      docLevels: levelsOfRole(row),
      permIds: [...(row.permIds || [])]
    })
  } else {
    dialog.editing = false
    dialog.builtin = false
    Object.assign(dialog.form, {
      roleId: null,
      roleCode: 'ROLE_',
      roleName: '',
      description: '',
      dataScope: 4,
      status: 0,
      docLevels: ['L4'],
      permIds: []
    })
  }
  dialog.visible = true
}

/** 弹窗完全打开后回显权限勾选（destroy-on-close 保证树是新建的） */
function applyCheckedPerms() {
  nextTick(() => {
    if (!permTreeRef.value) return
    permTreeRef.value.setCheckedKeys(collectEnabledCheckedKeys())
  })
}

function collectEnabledCheckedKeys() {
  const wanted = new Set(dialog.form.permIds.map((id) => String(id)))
  const result = []
  const walk = (nodes) => {
    for (const n of nodes || []) {
      if (wanted.has(String(n.id)) && !isNodeDisabled(n)) result.push(n.id)
      walk(n.children)
    }
  }
  walk(permTree.value)
  return result
}

function onPermCheck() {
  syncCheckedFromTree()
}

function syncCheckedFromTree() {
  if (!permTreeRef.value) return
  dialog.form.permIds = permTreeRef.value.getCheckedKeys(true)
}

function checkAllPerms() {
  if (!permTreeRef.value) return
  const keys = []
  const walk = (nodes) => {
    for (const n of nodes || []) {
      if (!isNodeDisabled(n)) keys.push(n.id)
      walk(n.children)
    }
  }
  walk(permTree.value)
  permTreeRef.value.setCheckedKeys(keys)
  syncCheckedFromTree()
}

function clearPerms() {
  permTreeRef.value?.setCheckedKeys([])
  dialog.form.permIds = []
}

async function submit() {
  try {
    await formRef.value.validate()
  } catch {
    return
  }
  syncCheckedFromTree()
  dialog.saving = true
  try {
    if (dialog.editing) {
      const payload = {
        roleName: dialog.form.roleName,
        description: dialog.form.description,
        dataScope: dialog.form.dataScope,
        docLevels: [...dialog.form.docLevels],
        permIds: dialog.form.permIds
      }
      // 内置角色不可停用，状态由后端保护；自定义角色可切换
      if (!dialog.builtin) payload.status = dialog.form.status
      await userManageApi.updateRole(dialog.form.roleId, payload)
      ElMessage.success('角色已保存')
    } else {
      await userManageApi.createRole({
        roleCode: dialog.form.roleCode,
        roleName: dialog.form.roleName,
        description: dialog.form.description,
        dataScope: dialog.form.dataScope,
        docLevels: [...dialog.form.docLevels],
        permIds: dialog.form.permIds
      })
      ElMessage.success('角色创建成功')
    }
    dialog.visible = false
    await loadAll()
  } catch (e) {
    // 校验失败 / 无权限 / 角色编码重复等已由请求拦截器或后端消息提示，保持弹窗便于修改
  } finally {
    dialog.saving = false
  }
}

async function removeRole(row) {
  try {
    await ElMessageBox.confirm(
      `确定删除角色「${row.roleName}」（${row.roleCode}）吗？删除后不可恢复。`,
      '删除角色',
      { type: 'warning', confirmButtonText: '删除', cancelButtonText: '取消' }
    )
  } catch {
    return
  }
  try {
    await userManageApi.removeRole(row.roleId)
    ElMessage.success('角色已删除')
    await loadAll()
  } catch (e) {
    // 后端拒绝原因（仍有用户绑定 / 为默认角色等）已由拦截器提示
  }
}

onMounted(loadAll)
</script>

<style scoped>
.role-manage-page { padding-bottom: 8px; }
.card-header { display: flex; align-items: center; justify-content: space-between; }
.card-title { display: flex; align-items: center; gap: 8px; font-size: 16px; font-weight: 600; }
.card-title .el-icon { color: #409eff; font-size: 20px; }
.search-bar { display: flex; gap: 10px; margin-bottom: 16px; }
.role-name { font-weight: 500; }
.ml6 { margin-left: 6px; }
.code-text {
  padding: 2px 6px;
  border-radius: 4px;
  background: var(--el-fill-color-light, #f4f4f5);
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
  font-size: 12px;
}
.page-tips {
  margin-top: 16px;
  padding: 12px 14px;
  border-radius: 8px;
  background: var(--el-fill-color-lighter, #f8f9fb);
  border: 1px solid var(--el-border-color-lighter, #ebeef5);
  font-size: 12px;
  line-height: 1.9;
  color: var(--el-text-color-secondary, #909399);
}
.page-tips .el-icon { vertical-align: -2px; margin-right: 4px; color: #409eff; }
.page-tips b { color: var(--el-text-color-primary, #303133); }
.field-tip { margin-top: 4px; font-size: 12px; line-height: 1.6; color: var(--el-text-color-secondary, #909399); }
.doc-level-box { width: 100%; display: flex; align-items: center; flex-wrap: wrap; gap: 8px; }
.doc-level-group { flex-wrap: wrap; }
.doc-level-quick { display: inline-flex; align-items: center; gap: 2px; }
.doc-level-tags { display: flex; flex-wrap: wrap; gap: 4px; }
.perm-panel {
  width: 100%;
  border: 1px solid var(--el-border-color-lighter, #ebeef5);
  border-radius: 8px;
  padding: 10px 12px;
  background: var(--el-fill-color-blank, #fff);
}
.perm-panel-head { display: flex; align-items: center; justify-content: space-between; gap: 8px; margin-bottom: 8px; font-size: 13px; }
.perm-quick { display: flex; align-items: center; gap: 4px; flex-shrink: 0; }
.perm-tree-wrap { max-height: 300px; overflow: auto; padding: 4px 0; }
.perm-node { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; }
.perm-name { font-size: 13px; }
.perm-code { font-size: 11px; color: var(--el-text-color-secondary, #909399); font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace; }
</style>
