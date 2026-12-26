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
        <el-table-column prop="roleName" label="角色" width="120">
          <template #default="{ row }">
            <el-tag size="small" :type="row.roleName === '超级管理员' ? 'danger' : row.roleName === '管理员' ? 'warning' : 'info'" effect="light">
              {{ row.roleName }}
            </el-tag>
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
    <el-dialog v-model="dialogVisible" :title="editing ? '编辑用户' : '新增用户'" width="480px">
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
        <el-form-item label="状态" prop="status">
          <el-switch v-model="form.status" :active-value="0" :inactive-value="1" active-text="正常" inactive-text="停用" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" @click="saveUser">确定</el-button>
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
const keyword = ref('')
const loading = ref(false)
const dialogVisible = ref(false)
const editing = ref(false)
const formRef = ref(null)
const form = reactive({ id: null, username: '', password: '', nickname: '', email: '', phone: '', status: 0 })

const canAdd = computed(() => menuStore.hasPermission('user:add'))
const canEdit = computed(() => menuStore.hasPermission('user:edit'))
const canDelete = computed(() => menuStore.hasPermission('user:delete'))
const scopeTip = computed(() => {
  if (canAdd.value) return '当前角色：超级管理员 — 可查看全部数据，并执行新增、编辑、删除操作'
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
    Object.assign(form, { id: row.id, username: row.username, password: '', nickname: row.nickname || '', email: row.email || '', phone: row.phone || '', status: row.status })
  } else {
    Object.assign(form, { id: null, username: '', password: '', nickname: '', email: '', phone: '', status: 0 })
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
    try {
      if (editing.value) {
        await userManageApi.update(form.id, payload)
        ElMessage.success('修改成功')
      } else {
        await userManageApi.create(payload)
        ElMessage.success('新增成功')
      }
      dialogVisible.value = false
      await loadUsers()
    } catch (e) {
      // 403 / 409 等由响应拦截器统一提示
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

onMounted(loadUsers)
</script>

<style scoped>
.card-header { display: flex; align-items: center; justify-content: space-between; }
.search-bar { display: flex; gap: 10px; margin-bottom: 16px; }
.page-tip { display: flex; align-items: center; gap: 8px; margin-top: 16px; padding: 12px; background: #f4f4f5; border-radius: 6px; font-size: 12px; color: #909399; }
.page-tip .el-icon { color: #409eff; flex-shrink: 0; }
</style>
