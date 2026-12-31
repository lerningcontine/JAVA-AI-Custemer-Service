<template>
  <div class="settings-page">
    <el-card shadow="never" class="settings-card">
      <template #header>
        <div class="card-head">
          <div class="card-title">
            <el-icon><Operation /></el-icon>
            <span>系统设置</span>
          </div>
          <el-tag size="small" type="warning" effect="light">仅超级管理员可修改</el-tag>
        </div>
      </template>

      <div v-loading="loading">
        <!-- 客服接待上限 -->
        <div class="setting-block">
          <div class="setting-info">
            <div class="setting-name">每名客服最多同时接待客户数</div>
            <div class="setting-desc">
              人工客服在线接待时，每人同时进行中的人工会话数量上限。达到上限后，新转人工的客户将进入排队，等待有接待名额的客服接入。
              默认 <b>{{ defaultCapacity }}</b> 位，可设置范围 {{ min }} ~ {{ max }} 位；保存后立即生效，无需重启服务。
            </div>
          </div>
          <div class="setting-control">
            <el-input-number
              v-model="capacity"
              :min="min"
              :max="max"
              :step="1"
              step-strictly
              controls-position="right"
              :disabled="loading || saving"
            />
            <span class="unit">位 / 人</span>
            <el-button
              type="primary"
              :loading="saving"
              :disabled="loading || capacity === currentCapacity"
              @click="save"
            >保存</el-button>
          </div>
        </div>
        <div class="setting-tip">
          <el-icon><InfoFilled /></el-icon>
          <span>
            当前生效：每名客服最多同时接待 <b>{{ currentCapacity }}</b> 位客户。
            调整后将立即广播给所有在线客服，并按新上限尝试接入排队中的客户。
          </span>
        </div>

        <el-divider class="setting-divider" />

        <!-- 默认创建账户的角色 -->
        <div class="setting-block">
          <div class="setting-info">
            <div class="setting-name">默认创建账户的角色</div>
            <div class="setting-desc">
              新用户在登录页自助注册，或管理员在「用户管理」中新增用户但未手动指定角色时，账户将自动绑定该角色。
              默认 <b>{{ defaultRoleText }}</b>。保存后立即生效，无需重启服务。
            </div>
          </div>
          <div class="setting-control">
            <el-select
              v-model="defaultRoleId"
              placeholder="请选择默认角色"
              style="width: 220px"
              :disabled="loading || savingDefaultRole"
            >
              <el-option
                v-for="r in defaultRoleOptions"
                :key="r.roleId"
                :label="`${r.roleName}（${r.roleCode}）`"
                :value="r.roleId"
              />
            </el-select>
            <el-button
              type="primary"
              :loading="savingDefaultRole"
              :disabled="loading || defaultRoleId == null || defaultRoleId === currentDefaultRoleId"
              @click="saveDefaultRole"
            >保存</el-button>
          </div>
        </div>
        <div class="setting-tip">
          <el-icon><InfoFilled /></el-icon>
          <span>
            当前生效：新账户默认角色为 <b>{{ currentDefaultRoleName }}</b>。
            超级管理员、管理员以及含角色专属权限（人工客服工作台 / 内部工具 / 系统设置）的角色不可设为默认角色，避免注册账号直接获得管理权限；可选角色由「角色管理」维护。
          </span>
        </div>
      </div>
    </el-card>
  </div>
</template>

<script setup>
import { computed, ref, onMounted } from 'vue'
import { ElMessage } from 'element-plus'
import { Operation, InfoFilled } from '@element-plus/icons-vue'
import { humanApi } from '@/api/human'
import { userManageApi } from '@/api/userManage'

// ===== 客服接待上限 =====
const loading = ref(true)
const saving = ref(false)
const capacity = ref(10)
const currentCapacity = ref(10)
const min = ref(1)
const max = ref(100)
const defaultCapacity = ref(10)

// ===== 默认创建账户的角色 =====
const savingDefaultRole = ref(false)
const defaultRoleId = ref(null)
const currentDefaultRoleId = ref(null)
const currentDefaultRoleName = ref('-')
const defaultRoleText = ref('普通用户（ROLE_USER）')
const allRoles = ref([])
// 含角色专属权限的角色不可作为默认角色（与后端校验保持一致）
const EXCLUSIVE_PERM_IDS = new Set([4, 13, 17, 18, 19, 24, 25])
const defaultRoleOptions = computed(() =>
  allRoles.value.filter((r) => {
    if (r.status !== 0 && r.status !== undefined) return false
    if (r.roleCode === 'ROLE_ADMIN') return false
    const perms = Array.isArray(r.permIds) ? r.permIds : []
    return !perms.some((id) => EXCLUSIVE_PERM_IDS.has(Number(id)))
  })
)

async function load() {
  loading.value = true
  try {
    const [capRes, defRes, roleRes] = await Promise.all([
      humanApi.getAgentCapacity().catch(() => null),
      userManageApi.getDefaultRole().catch(() => null),
      userManageApi.roles().catch(() => null)
    ])
    const d = capRes?.data || {}
    if (d.capacity != null) {
      currentCapacity.value = d.capacity
      capacity.value = d.capacity
    }
    if (d.min != null) min.value = d.min
    if (d.max != null) max.value = d.max
    if (d.defaultCapacity != null) defaultCapacity.value = d.defaultCapacity

    allRoles.value = Array.isArray(roleRes?.data) ? roleRes.data : []
    const rd = defRes?.data || {}
    if (rd.defaultRoleId != null) {
      currentDefaultRoleId.value = rd.defaultRoleId
      defaultRoleId.value = rd.defaultRoleId
      currentDefaultRoleName.value = rd.roleName ? `${rd.roleName}（${rd.roleCode}）` : String(rd.defaultRoleId)
      defaultRoleText.value = rd.roleName ? `${rd.roleName}（${rd.roleCode}）` : `角色 ID ${rd.defaultRoleId}`
    }
  } catch (e) {
    // 403/网络异常已由请求拦截器统一提示
  } finally {
    loading.value = false
  }
}

async function save() {
  if (!Number.isInteger(capacity.value)) {
    ElMessage.warning('接待上限必须为整数')
    return
  }
  saving.value = true
  try {
    const res = await humanApi.updateAgentCapacity(capacity.value)
    const d = res?.data || {}
    currentCapacity.value = d.saved ?? d.capacity ?? capacity.value
    capacity.value = currentCapacity.value
    ElMessage.success(`已保存：每名客服最多同时接待 ${currentCapacity.value} 位客户，立即生效`)
  } catch (e) {
    // 校验失败（400）/无权限（403）已由请求拦截器统一提示
  } finally {
    saving.value = false
  }
}

async function saveDefaultRole() {
  savingDefaultRole.value = true
  try {
    const res = await userManageApi.updateDefaultRole(defaultRoleId.value)
    const d = res?.data || {}
    currentDefaultRoleId.value = d.defaultRoleId ?? defaultRoleId.value
    defaultRoleId.value = currentDefaultRoleId.value
    currentDefaultRoleName.value = d.roleName ? `${d.roleName}（${d.roleCode}）` : String(currentDefaultRoleId.value)
    defaultRoleText.value = currentDefaultRoleName.value
    ElMessage.success(`已保存：新账户默认角色为 ${currentDefaultRoleName.value}，立即生效`)
  } catch (e) {
    // 校验失败（400）/无权限（403）已由请求拦截器统一提示
  } finally {
    savingDefaultRole.value = false
  }
}

onMounted(load)
</script>

<style scoped>
.settings-page { padding-bottom: 8px; }
.settings-card { border-radius: 10px; }
.card-head { display: flex; align-items: center; justify-content: space-between; gap: 12px; }
.card-title { display: flex; align-items: center; gap: 8px; font-size: 16px; font-weight: 600; color: var(--app-text, #303133); }
.card-title .el-icon { color: #409eff; font-size: 20px; }

.setting-block {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 24px;
  flex-wrap: wrap;
  padding: 8px 0 16px;
}
.setting-info { flex: 1; min-width: 280px; }
.setting-name { font-size: 14px; font-weight: 600; color: var(--app-text, #303133); }
.setting-desc {
  margin-top: 6px;
  font-size: 13px;
  line-height: 1.7;
  color: var(--app-text-secondary, #909399);
}
.setting-desc b { color: var(--app-text, #303133); }
.setting-control { display: flex; align-items: center; gap: 10px; flex-wrap: wrap; }
.setting-control .unit { font-size: 13px; color: var(--app-text-secondary, #909399); }
.setting-divider { margin: 8px 0 20px; }

.setting-tip {
  display: flex;
  align-items: flex-start;
  gap: 8px;
  padding: 10px 12px;
  border-radius: 8px;
  background: rgba(64, 158, 255, 0.08);
  border: 1px solid var(--app-border, #e4e7ed);
  font-size: 13px;
  line-height: 1.6;
  color: var(--app-text-secondary, #606266);
}
.setting-tip .el-icon { margin-top: 2px; color: #409eff; flex-shrink: 0; }
.setting-tip b { color: var(--app-text, #303133); }
</style>
