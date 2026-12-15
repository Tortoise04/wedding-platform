import http from './http'

// 智能助手「小缘」的接口封装。
// 注意:chat 需要登录(后端 @RequireLogin);recommend 公开,游客也能用。

// 对话:message 必填,conversationId 续聊时带上
export function agentChat(payload) {
  return http.post('/agent/chat', payload, { timeout: 60000 })
}

// 推荐:结构化条件 + 关键词
export function agentRecommend(payload) {
  return http.post('/agent/recommend', payload, { timeout: 20000 })
}

// 我的历史对话(按最近活跃排序)
export function listConversations() {
  return http.get('/agent/conversations')
}

// 某条历史对话的完整消息(后端会校验归属)
export function getConversation(id) {
  return http.get(`/agent/conversations/${id}`)
}

// 某条历史回答的执行轨迹（后端校验归属；没有留轨迹时返回业务错误）
export function getMessageTrace(messageId) {
  return http.get(`/agent/messages/${messageId}/trace`)
}

// 婚礼方案对话：每轮要么追问，要么返回方案
// 与 /agent/chat 同用 60s 超时：方案轮次要先调模型抽槽位、齐了还可能在同轮生成方案，
// 默认 15s 在模型抖动时可能先在前端超时（服务端其实已完成，重试会误以为没成功）。
export function agentPlanChat(body) {
  return http.post('/agent/plan/chat', body, { timeout: 60000 })
}

// 我的方案
export function myPlans() {
  return http.get('/agent/plans')
}

// 单份方案详情（只能看自己的；列表页拿到 id 后按需取全文）
export function getPlan(id) {
  return http.get(`/agent/plans/${id}`)
}
