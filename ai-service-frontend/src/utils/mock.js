// 前端演示数据
// 说明：后端目前仅实现 user-permissions（登录/注册），AI 客服等业务模块尚为骨架，
// 以下数据用于界面展示与交互演示，待后端对应接口就绪后替换即可。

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
