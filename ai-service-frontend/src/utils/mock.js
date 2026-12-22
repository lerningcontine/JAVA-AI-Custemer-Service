// 前端演示数据
// 说明：后端目前仅实现 user-permissions（登录/注册），AI 客服等业务模块尚为骨架，
// 以下数据用于界面展示与交互演示，待后端对应接口就绪后替换即可。

export const dashboardStats = [
  { key: 'sessions', title: '今日会话', value: 128, trend: 12.5, icon: 'ChatDotRound', color: '#409eff' },
  { key: 'users', title: '活跃用户', value: 86, trend: 8.2, icon: 'User', color: '#67c23a' },
  { key: 'resolve', title: 'AI 解决率', value: '92.6%', trend: 3.1, icon: 'DataLine', color: '#e6a23c' },
  { key: 'response', title: '平均响应', value: '1.8s', trend: -5.4, icon: 'Timer', color: '#909399' }
]

export const weeklyTrend = {
  days: ['周一', '周二', '周三', '周四', '周五', '周六', '周日'],
  aiSessions: [82, 96, 110, 98, 135, 120, 128],
  humanSessions: [22, 18, 26, 20, 30, 15, 12]
}

export const sessionList = [
  { id: 'S20261222001', user: '张伟', avatar: '张', type: 'AI', channel: '网页', question: '如何重置登录密码？', status: '已解决', time: '2026-12-22 09:32', duration: '1分12秒' },
  { id: 'S20261222002', user: '李娜', avatar: '李', type: '人工', channel: '小程序', question: '订单退款进度查询', status: '处理中', time: '2026-12-22 09:18', duration: '4分36秒' },
  { id: 'S20261222003', user: '王强', avatar: '王', type: 'AI', channel: '网页', question: '发票开具流程咨询', status: '已解决', time: '2026-12-22 08:57', duration: '2分05秒' },
  { id: 'S20261222004', user: '赵敏', avatar: '赵', type: 'AI', channel: 'App', question: '会员权益有哪些？', status: '已解决', time: '2026-12-22 08:41', duration: '48秒' },
  { id: 'S20261221009', user: '陈静', avatar: '陈', type: '人工', channel: '网页', question: '账号异常处理', status: '已关闭', time: '2026-12-21 17:22', duration: '8分14秒' },
  { id: 'S20261221008', user: '刘洋', avatar: '刘', type: 'AI', channel: '小程序', question: '配送范围查询', status: '已解决', time: '2026-12-21 16:50', duration: '1分33秒' }
]

export const userList = [
  { id: 1, username: 'admin', nickname: '系统管理员', email: 'admin@example.com', phone: '138****0001', status: 0, role: '管理员', createdAt: '2026-12-01' },
  { id: 2, username: 'cs_zhang', nickname: '张客服', email: 'zhang@example.com', phone: '138****0002', status: 0, role: '客服', createdAt: '2026-12-05' },
  { id: 3, username: 'cs_li', nickname: '李客服', email: 'li@example.com', phone: '138****0003', status: 0, role: '客服', createdAt: '2026-12-08' },
  { id: 4, username: 'demo_test_1222', nickname: '测试用户', email: 'demo1222@test.com', phone: '-', status: 0, role: '普通用户', createdAt: '2026-12-22' },
  { id: 5, username: 'audit_wang', nickname: '王审核', email: 'wang@example.com', phone: '138****0005', status: 1, role: '审核员', createdAt: '2026-12-12' }
]

export const humanQueue = [
  { id: 'Q001', user: '李娜', avatar: '李', channel: '小程序', question: '订单退款进度查询', wait: '2分15秒', level: '普通', status: 'waiting' },
  { id: 'Q002', user: '孙浩', avatar: '孙', channel: '网页', question: '支付失败但已扣款', wait: '4分02秒', level: '紧急', status: 'waiting' },
  { id: 'Q003', user: '周婷', avatar: '周', channel: 'App', question: '修改绑定手机号', wait: '35秒', level: '普通', status: 'waiting' }
]

export const aiQuickQuestions = [
  '如何重置登录密码？',
  '订单退款需要多久？',
  '发票开具流程是什么？',
  '会员权益有哪些？'
]
