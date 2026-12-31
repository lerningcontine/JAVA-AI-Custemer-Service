import request from '@/utils/request'

// 工作台运营统计（真实会话数据），经网关 /user-serv/ai-serv 转发至 ai-service
// 需要当前角色拥有 sessions:view 权限（超级管理员 / 管理员 / 客服默认拥有）
export const dashboardApi = {
  // 今日指标卡片 + 最近 7 天 AI / 人工会话趋势
  getOverview() {
    return request.get('/ai-serv/api/dashboard/overview')
  }
}
