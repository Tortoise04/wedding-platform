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
export function agentPlanChat(body) {
  return http.post('/agent/plan/chat', body)
}

// 我的方案
export function myPlans() {
  return http.get('/agent/plans')
}
