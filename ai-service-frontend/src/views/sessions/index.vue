<template>
  <div class="sessions-page">
    <el-card shadow="never">
      <!-- 搜索栏 -->
      <div class="search-bar">
        <el-input v-model="query.keyword" placeholder="搜索客户或咨询内容" clearable :prefix-icon="Search" style="width: 240px" />
        <el-select v-model="query.type" placeholder="会话类型" clearable style="width: 130px">
          <el-option label="AI" value="AI" />
          <el-option label="人工" value="人工" />
        </el-select>
        <el-select v-model="query.status" placeholder="状态" clearable style="width: 130px">
          <el-option label="已解决" value="已解决" />
          <el-option label="处理中" value="处理中" />
          <el-option label="已关闭" value="已关闭" />
        </el-select>
        <el-date-picker v-model="query.dateRange" type="daterange" range-separator="至" start-placeholder="开始日期" end-placeholder="结束日期" style="width: 260px" />
        <el-button type="primary" :icon="Search" @click="handleSearch">查询</el-button>
        <el-button :icon="Refresh" @click="resetQuery">重置</el-button>
      </div>

      <!-- 表格 -->
      <el-table :data="pagedData" stripe size="default" v-loading="loading">
        <el-table-column prop="id" label="会话编号" width="150" />
        <el-table-column prop="user" label="客户" width="120">
          <template #default="{ row }">
            <div class="cell-user"><el-avatar :size="28">{{ row.avatar }}</el-avatar>{{ row.user }}</div>
          </template>
        </el-table-column>
        <el-table-column prop="type" label="类型" width="90">
          <template #default="{ row }"><el-tag :type="row.type === 'AI' ? 'primary' : 'success'" size="small">{{ row.type }}</el-tag></template>
        </el-table-column>
        <el-table-column prop="channel" label="渠道" width="100" />
        <el-table-column prop="question" label="咨询内容" min-width="180" show-overflow-tooltip />
        <el-table-column prop="status" label="状态" width="100">
          <template #default="{ row }"><el-tag :type="statusType(row.status)" size="small" effect="light">{{ row.status }}</el-tag></template>
        </el-table-column>
        <el-table-column prop="duration" label="时长" width="90" />
        <el-table-column prop="time" label="时间" width="170" />
        <el-table-column label="操作" width="90" fixed="right">
          <template #default="{ row }"><el-button link type="primary" @click="viewDetail(row)">详情</el-button></template>
        </el-table-column>
      </el-table>

      <!-- 分页 -->
      <div class="pagination">
        <el-pagination
          v-model:current-page="page.current"
          v-model:page-size="page.size"
          :total="filteredData.length"
          :page-sizes="[5, 10, 20]"
          layout="total, sizes, prev, pager, next, jumper"
          background
        />
      </div>
    </el-card>

    <!-- 详情弹窗 -->
    <el-dialog v-model="detailVisible" title="会话详情" width="520px">
      <el-descriptions v-if="currentDetail" :column="2" border>
        <el-descriptions-item label="会话编号">{{ currentDetail.id }}</el-descriptions-item>
        <el-descriptions-item label="客户">{{ currentDetail.user }}</el-descriptions-item>
        <el-descriptions-item label="类型">{{ currentDetail.type }}</el-descriptions-item>
        <el-descriptions-item label="渠道">{{ currentDetail.channel }}</el-descriptions-item>
        <el-descriptions-item label="状态">{{ currentDetail.status }}</el-descriptions-item>
        <el-descriptions-item label="时长">{{ currentDetail.duration }}</el-descriptions-item>
        <el-descriptions-item label="咨询内容" :span="2">{{ currentDetail.question }}</el-descriptions-item>
        <el-descriptions-item label="时间" :span="2">{{ currentDetail.time }}</el-descriptions-item>
      </el-descriptions>
      <template #footer>
        <el-button @click="detailVisible = false">关闭</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import { ref, reactive, computed } from 'vue'
import { ElMessage } from 'element-plus'
import { Search, Refresh } from '@element-plus/icons-vue'
import { sessionList } from '@/utils/mock'

const allData = ref([...sessionList])
const loading = ref(false)
const query = reactive({ keyword: '', type: '', status: '', dateRange: '' })
const appliedQuery = reactive({ keyword: '', type: '', status: '' })
const page = reactive({ current: 1, size: 5 })
const detailVisible = ref(false)
const currentDetail = ref(null)

const filteredData = computed(() => {
  return allData.value.filter((row) => {
    if (appliedQuery.keyword && !row.user.includes(appliedQuery.keyword) && !row.question.includes(appliedQuery.keyword)) return false
    if (appliedQuery.type && row.type !== appliedQuery.type) return false
    if (appliedQuery.status && row.status !== appliedQuery.status) return false
    return true
  })
})

const pagedData = computed(() => {
  const start = (page.current - 1) * page.size
  return filteredData.value.slice(start, start + page.size)
})

function handleSearch() {
  Object.assign(appliedQuery, query)
  page.current = 1
  ElMessage.success('查询完成')
}

function resetQuery() {
  Object.assign(query, { keyword: '', type: '', status: '', dateRange: '' })
  Object.assign(appliedQuery, { keyword: '', type: '', status: '' })
  page.current = 1
}

function viewDetail(row) {
  currentDetail.value = row
  detailVisible.value = true
}

function statusType(status) {
  return { '已解决': 'success', '处理中': 'warning', '已关闭': 'info' }[status] || 'info'
}
</script>

<style scoped>
.search-bar { display: flex; gap: 10px; flex-wrap: wrap; margin-bottom: 16px; }
.cell-user { display: flex; align-items: center; gap: 8px; }
.pagination { display: flex; justify-content: flex-end; margin-top: 16px; }
</style>
