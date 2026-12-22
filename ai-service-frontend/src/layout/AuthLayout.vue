<template>
  <div class="auth-layout">
    <!-- 左侧品牌展示区 -->
    <div class="brand-panel">
      <div class="brand-overlay"></div>
      <div class="brand-content">
        <div class="brand-logo">
          <el-icon><ChatDotRound /></el-icon>
          <span>AI 智能客服平台</span>
        </div>
        <h2 class="brand-title">让每一次服务<br />都更智能、更高效</h2>
        <p class="brand-subtitle">面向员工的 AI 客服工作台，人机协同，随时响应</p>
        <ul class="brand-features">
          <li><el-icon><Select /></el-icon><span>AI 智能应答，秒级响应</span></li>
          <li><el-icon><Select /></el-icon><span>人工无缝接管，服务不中断</span></li>
          <li><el-icon><Select /></el-icon><span>数据看板，洞察服务全局</span></li>
        </ul>
      </div>
      <p class="brand-footer">© 2026 AI Customer Service · 保留所有权利</p>
    </div>

    <!-- 右侧表单区 -->
    <div class="form-panel">
      <div class="form-wrapper">
        <slot />
      </div>
    </div>
  </div>
</template>

<script setup>
</script>

<style scoped>
.auth-layout {
  display: flex;
  min-height: 100vh;
  background: #fff;
}

/* 左侧品牌区 */
.brand-panel {
  position: relative;
  width: 48%;
  min-height: 100vh;
  background: linear-gradient(150deg, #1e3c72 0%, #2a5298 55%, #2b6cb0 100%);
  overflow: hidden;
  display: flex;
  flex-direction: column;
  justify-content: center;
  padding: 60px;
  color: #fff;
}

.brand-overlay {
  position: absolute;
  top: -120px;
  right: -120px;
  width: 360px;
  height: 360px;
  border-radius: 50%;
  background: rgba(255, 255, 255, 0.06);
}

.brand-overlay::after {
  content: '';
  position: absolute;
  bottom: 140px;
  right: 200px;
  width: 220px;
  height: 220px;
  border-radius: 50%;
  background: rgba(255, 255, 255, 0.05);
}

.brand-content {
  position: relative;
  z-index: 1;
}

.brand-logo {
  display: flex;
  align-items: center;
  gap: 12px;
  font-size: 22px;
  font-weight: 600;
  margin-bottom: 60px;
}

.brand-logo .el-icon {
  font-size: 32px;
}

.brand-title {
  font-size: 42px;
  line-height: 1.35;
  margin: 0 0 20px;
  font-weight: 600;
}

.brand-subtitle {
  font-size: 16px;
  color: rgba(255, 255, 255, 0.8);
  margin: 0 0 44px;
}

.brand-features {
  list-style: none;
  padding: 0;
  margin: 0;
  display: flex;
  flex-direction: column;
  gap: 18px;
}

.brand-features li {
  display: flex;
  align-items: center;
  gap: 12px;
  font-size: 15px;
  color: rgba(255, 255, 255, 0.92);
}

.brand-features .el-icon {
  font-size: 18px;
  color: #7ec8ff;
}

.brand-footer {
  position: absolute;
  bottom: 30px;
  left: 60px;
  font-size: 12px;
  color: rgba(255, 255, 255, 0.5);
}

/* 右侧表单区 */
.form-panel {
  flex: 1;
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 40px;
}

.form-wrapper {
  width: 100%;
  max-width: 420px;
}

/* 响应式：窄屏隐藏品牌区 */
@media (max-width: 900px) {
  .brand-panel {
    display: none;
  }

  .form-panel {
    padding: 30px 20px;
  }
}
</style>
