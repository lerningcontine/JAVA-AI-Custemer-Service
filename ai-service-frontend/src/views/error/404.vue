<template>
  <div class="error-page">
    <div class="error-code">404</div>
    <p class="error-desc">抱歉，你访问的页面不存在</p>
    <el-button type="primary" @click="$router.push('/')">返回首页</el-button>
  </div>
</template>

<script setup>
</script>

<style scoped>
.error-page {
  height: 100vh;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  background: var(--app-bg);
}

.error-code {
  font-size: 120px;
  font-weight: 700;
  color: var(--app-primary);
  line-height: 1;
}

.error-desc {
  font-size: 18px;
  color: var(--app-text-secondary);
  margin: 20px 0 30px;
}
</style>
