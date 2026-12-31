<template>
  <div class="user-manage-page">
    <el-card shadow="never">
      <template #header>
        <div class="card-header">
          <span>用户列表</span>
          <el-button v-permission="'user:add'" type="primary" size="small" :icon="Plus" @click="openDialog()">新增用户</el-button>
        </div>
      </template>

      <div class="search-bar">
        <el-input v-model="keyword" placeholder="搜索用户名/昵称/邮箱" clearable :prefix-icon="Search" style="width: 260px" />
        <el-button :icon="Search" @click="keyword = keyword">查询</el-button>
      </div>

      <el-table :data="filteredUsers" stripe v-loading="loading">
        <el-table-column prop="id" label="ID" width="180" />
        <el-table-column prop="username" label="用户名" width="140" />
        <el-table-column prop="nickname" label="昵称" width="140" />
        <el-table-column prop="email" label="邮箱" min-width="180" />
        <el-table-column prop="phone" label="手机号" width="140" />
        <el-table-column prop="roleName" label="角色" min-width="180">
          <template #default="{ row }">
            <div class="role-tags">
              <el-tag
                v-for="name in roleNamesOf(row)"
                :key="name"
                size="small"
                :type="roleTagType(name)"
                effect="light"
              >{{ name }}</el-tag>
            </div>
          </template>
        </el-table-column>
        <el-table-column prop="status" label="状态" width="100">
          <template #default="{ row }">
            <el-tag :type="row.status === 0 ? 'success' : 'danger'" size="small">{{ row.status === 0 ? '正常' : '停用' }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="createdAt" label="创建时间" width="120">
          <template #default="{ row }">{{ (row.createdAt || '').slice(0, 10) }}</template>
        </el-table-column>
        <el-table-column v-if="canEdit || canDelete" label="操作" width="140" fixed="right">
          <template #default="{ row }">
            <el-button v-permission="'user:edit'" link type="primary" size="small" @click="openDialog(row)">编辑</el-button>
            <el-button v-permission="'user:delete'" link type="danger" size="small" @click="removeUser(row)">删除</el-button>
          </template>
        </el-table-column>
      </el-table>

      <div class="page-tip">
        <el-icon><InfoFilled /></el-icon>
        {{ scopeTip }}
      </div>
    </el-card>

    <!-- 编辑/新增弹窗（仅具备操作权限的角色可打开） -->
    <el-dialog v-model="dialogVisible" :title="editing ? '编辑用户' : '新增用户'" width="500px">
      <el-form ref="formRef" :model="form" :rules="rules" label-width="80px">
        <el-form-item label="用户名" prop="username">
          <el-input v-model="form.username" :disabled="editing" />
        </el-form-item>
        <el-form-item v-if="!editing" label="初始密码">
          <el-input v-model="form.password" placeholder="留空默认 123456" />
        </el-form-item>
        <el-form-item label="昵称" prop="nickname">
          <el-input v-model="form.nickname" />
        </el-form-item>
        <el-form-item label="邮箱" prop="email">
          <el-input v-model="form.email" />
        </el-form-item>
        <el-form-item label="手机号" prop="phone">
          <el-input v-model="form.phone" />
        </el-form-item>
        <el-form-item label="角色">
          <el-select v-model="form.roleIds" multiple placeholder="请选择角色（可多选）" style="width: 100%">
            <el-option
              v-for="r in roleOptions"
              :key="r.roleId"
              :label="r.roleName"
              :value="r.roleId"
            >
              <span>{{ r.roleName }}</span>
              <span class="option-code">{{ r.roleCode }}</span>
            </el-option>
          </el-select>
          <div class="field-tip">一个账号可分配多个角色，登录时由用户选择以哪个角色进入系统</div>
        </el-form-item>
        <el-form-item label="状态" prop="status">
          <el-switch v-model="form.status" :active-value="0" :inactive-value="1" active-text="正常" inactive-text="停用" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="saveUser">确定</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import { ref, reactive, computed, onMounted } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Plus, Search, InfoFilled } from '@element-plus/icons-vue'
import { userManageApi } from '@/api/userManage'
import { encryptPassword } from '@/utils/rsa'
import { useMenuStore } from '@/stores/menu'

const menuStore = useMenuStore()
const users = ref([])
const roleOptions = ref([])
const keyword = ref('')
const loading = ref(false)
const saving = ref(false)
const dialogVisible = ref(false)
const editing = ref(false)
const formRef = ref(null)
const form = reactive({ id: null, username: '', password: '', nickname: '', email: '', phone: '', status: 0, roleIds: [] })
// 编辑前的角色 ID 列表，用于判断是否需要调用角色分配接口
let originalRoleIds = []

const canAdd = computed(() => menuStore.hasPermission('user:add'))
const canEdit = computed(() => menuStore.hasPermission('user:edit'))
const canDelete = computed(() => menuStore.hasPermission('user:delete'))
const scopeTip = computed(() => {
  if (canAdd.value) return '当前角色：超级管理员 — 默认拥有全部权限，可查看全部数据，并执行新增、编辑、删除及角色分配操作'
  if (menuStore.hasRole('ROLE_MANAGER')) return '当前角色：管理员 — 可查看全部导航与数据，但无数据操作权限（写操作由后端强制 403）'
  return '当前角色：普通用户 — 仅能查看本人数据及已授权导航'
})

const rules = {
  username: [{ required: true, message: '请输入用户名', trigger: 'blur' }]
}

const filteredUsers = computed(() => {
  if (!keyword.value) return users.value
  const kw = keyword.value.toLowerCase()
  return users.value.filter((u) =>
    u.username.toLowerCase().includes(kw) || (u.nickname || '').includes(kw) || (u.email || '').toLowerCase().includes(kw)
  )
})

function roleNamesOf(row) {
  const names = (row.roleName || '').split('、').filter(Boolean)
  return names.length ? names : []
}

function roleTagType(name) {
  if (name === '超级管理员') return 'danger'
  if (name === '管理员') return 'warning'
  if (name === '人工客服') return 'success'
  return 'info'
}

// 角色 ID 由后端以字符串返回（Long 防精度丢失），这里统一保持字符串，确保与 el-select 选项 value 严格匹配
function toRoleIdList(raw) {
  return String(raw || '')
    .split(',')
    .map((s) => s.trim())
    .filter(Boolean)
}

function isSameRoleSet(a, b) {
  const sa = [...new Set(a)].sort((x, y) => Number(x) - Number(y)).join(',')
  const sb = [...new Set(b)].sort((x, y) => Number(x) - Number(y)).join(',')
  return sa === sb
}

let defaultRoleId = null

async function loadRoles() {
  try {
    const res = await userManageApi.roles()
    // 仅展示启用中的角色（角色管理返回全部角色，含已停用）
    roleOptions.value = (Array.isArray(res?.data) ? res.data : []).filter((r) => r.status === undefined || r.status === 0)
  } catch (e) {
    roleOptions.value = []
  }
}

// 系统设置中的「默认创建账户的角色」：新增用户未手动选择角色时预填
async function loadDefaultRole() {
  try {
    const res = await userManageApi.getDefaultRole()
    defaultRoleId = res?.data?.defaultRoleId ?? null
  } catch (e) {
    defaultRoleId = null
  }
}

async function loadUsers() {
  loading.value = true
  try {
    const res = await userManageApi.list()
    users.value = Array.isArray(res?.data) ? res.data : []
  } finally {
    loading.value = false
  }
}

function openDialog(row) {
  editing.value = !!row
  if (row) {
    const roleIds = toRoleIdList(row.roleIds)
    Object.assign(form, {
      id: row.id,
      username: row.username,
      password: '',
      nickname: row.nickname || '',
      email: row.email || '',
      phone: row.phone || '',
      status: row.status,
      roleIds
    })
    originalRoleIds = [...roleIds]
  } else {
    const defaultRole = roleOptions.value.find((r) => String(r.roleId) === String(defaultRoleId))
      || roleOptions.value.find((r) => r.roleCode === 'ROLE_USER')
    Object.assign(form, {
      id: null,
      username: '',
      password: '',
      nickname: '',
      email: '',
      phone: '',
      status: 0,
      roleIds: defaultRole ? [defaultRole.roleId] : []
    })
    originalRoleIds = []
  }
  dialogVisible.value = true
}

async function saveUser() {
  await formRef.value?.validate(async (valid) => {
    if (!valid) return
    const payload = {
      username: form.username,
      nickname: form.nickname,
      email: form.email,
      phone: form.phone,
      status: form.status
    }
    if (!editing.value && form.password) {
      const { value, encrypted } = await encryptPassword(form.password)
      payload.password = value
      payload.encrypted = encrypted
    }
    saving.value = true
    try {
      if (editing.value) {
        await userManageApi.update(form.id, payload)
        if (!isSameRoleSet(form.roleIds, originalRoleIds)) {
          if (!form.roleIds.length) {
            ElMessage.warning('至少保留一个角色，未修改角色')
          } else {
            await userManageApi.assignRoles(form.id, form.roleIds)
            ElMessage.success('用户信息与角色已更新，该用户需重新登录')
          }
        } else {
          ElMessage.success('修改成功')
        }
      } else {
        if (form.roleIds.length) {
          payload.roleIds = form.roleIds
        }
        await userManageApi.create(payload)
        ElMessage.success('新增成功')
      }
      dialogVisible.value = false
      await loadUsers()
    } catch (e) {
      // 403 / 409 等由响应拦截器统一提示
    } finally {
      saving.value = false
    }
  })
}

async function removeUser(row) {
  try {
    await ElMessageBox.confirm(`确定删除用户「${row.nickname || row.username}」吗？`, '提示', { type: 'warning' })
    await userManageApi.remove(row.id)
    ElMessage.success('删除成功')
    await loadUsers()
  } catch (e) {
    // 取消或后端拒绝
  }
}

onMounted(async () => {
  await Promise.all([loadRoles(), loadDefaultRole()])
  await loadUsers()
})
</script>

<style scoped>
.card-header { display: flex; align-items: center; justify-content: space-between; }
.search-bar { display: flex; gap: 10px; margin-bottom: 16px; }
.role-tags { display: flex; flex-wrap: wrap; gap: 4px; }
.option-code { float: right; color: #909399; font-size: 12px; }
.field-tip { margin-top: 4px; font-size: 12px; line-height: 1.5; color: #909399; }
.page-tip { display: flex; align-items: center; gap: 8px; margin-top: 16px; padding: 12px; background: #f4f4f5; border-radius: 6px; font-size: 12px; color: #909399; }
.page-tip .el-icon { color: #409eff; flex-shrink: 0; }
</style>
