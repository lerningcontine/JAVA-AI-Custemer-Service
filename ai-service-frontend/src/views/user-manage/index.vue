<template>
  <div class="user-manage-page">
    <el-card shadow="never">
      <template #header>
        <div class="card-header">
          <span>用户列表</span>
          <el-button type="primary" size="small" :icon="Plus" @click="openDialog()">新增用户</el-button>
        </div>
      </template>

      <div class="search-bar">
        <el-input v-model="keyword" placeholder="搜索用户名/昵称/邮箱" clearable :prefix-icon="Search" style="width: 260px" />
        <el-button :icon="Search" @click="keyword = keyword">查询</el-button>
      </div>

      <el-table :data="filteredUsers" stripe>
        <el-table-column prop="id" label="ID" width="80" />
        <el-table-column prop="username" label="用户名" width="140" />
        <el-table-column prop="nickname" label="昵称" width="140" />
        <el-table-column prop="email" label="邮箱" min-width="180" />
        <el-table-column prop="phone" label="手机号" width="140" />
        <el-table-column prop="role" label="角色" width="110">
          <template #default="{ row }"><el-tag size="small" :type="row.role === '管理员' ? 'danger' : 'info'" effect="light">{{ row.role }}</el-tag></template>
        </el-table-column>
        <el-table-column prop="status" label="状态" width="100">
          <template #default="{ row }">
            <el-tag :type="row.status === 0 ? 'success' : 'danger'" size="small">{{ row.status === 0 ? '正常' : '停用' }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="createdAt" label="创建时间" width="120" />
        <el-table-column label="操作" width="160" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" size="small" @click="openDialog(row)">编辑</el-button>
            <el-button link type="danger" size="small" @click="removeUser(row)">删除</el-button>
          </template>
        </el-table-column>
      </el-table>

      <div class="page-tip">
        <el-icon><InfoFilled /></el-icon>
        用户数据为前端演示数据。后端 user-permissions 已提供注册接口（真实写入 sys_user 表），用户列表接口待后端补充后即可对接。
      </div>
    </el-card>

    <!-- 编辑/新增弹窗 -->
    <el-dialog v-model="dialogVisible" :title="editing ? '编辑用户' : '新增用户'" width="480px">
      <el-form ref="formRef" :model="form" :rules="rules" label-width="80px">
        <el-form-item label="用户名" prop="username">
          <el-input v-model="form.username" :disabled="editing" />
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
        <el-form-item label="角色" prop="role">
          <el-select v-model="form.role" style="width: 100%">
            <el-option label="管理员" value="管理员" />
            <el-option label="客服" value="客服" />
            <el-option label="审核员" value="审核员" />
            <el-option label="普通用户" value="普通用户" />
          </el-select>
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
import { ref, reactive, computed } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Plus, Search, InfoFilled } from '@element-plus/icons-vue'
import { userList } from '@/utils/mock'

const users = ref([...userList])
const keyword = ref('')
const dialogVisible = ref(false)
const editing = ref(false)
const formRef = ref(null)
const form = reactive({ id: null, username: '', nickname: '', email: '', phone: '', role: '普通用户', status: 0 })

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

function openDialog(row) {
  editing.value = !!row
  if (row) {
    Object.assign(form, row)
  } else {
    Object.assign(form, { id: null, username: '', nickname: '', email: '', phone: '', role: '普通用户', status: 0 })
  }
  dialogVisible.value = true
}

async function saveUser() {
  await formRef.value?.validate(async (valid) => {
    if (!valid) return
    if (editing.value) {
      const idx = users.value.findIndex((u) => u.id === form.id)
      if (idx !== -1) users.value[idx] = { ...form }
      ElMessage.success('修改成功')
    } else {
      users.value.unshift({ ...form, id: Date.now(), createdAt: new Date().toISOString().slice(0, 10) })
      ElMessage.success('新增成功')
    }
    dialogVisible.value = false
  })
}

async function removeUser(row) {
  try {
    await ElMessageBox.confirm(`确定删除用户「${row.nickname || row.username}」吗？`, '提示', { type: 'warning' })
    users.value = users.value.filter((u) => u.id !== row.id)
    ElMessage.success('删除成功')
  } catch (e) {
    // 取消
  }
}
</script>

<style scoped>
.card-header { display: flex; align-items: center; justify-content: space-between; }
.search-bar { display: flex; gap: 10px; margin-bottom: 16px; }
.page-tip { display: flex; align-items: center; gap: 8px; margin-top: 16px; padding: 12px; background: #f4f4f5; border-radius: 6px; font-size: 12px; color: #909399; }
.page-tip .el-icon { color: #409eff; flex-shrink: 0; }
</style>
