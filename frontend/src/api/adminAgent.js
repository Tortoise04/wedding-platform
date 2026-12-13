import http from './http'

// 管理端 · 小缘监控台
export function listTurns(params) {
  return http.get('/admin/agent/turns', { params })
}

export function getTurn(id) {
  return http.get(`/admin/agent/turns/${id}`)
}

export function getAgentStats(days = 7) {
  return http.get('/admin/agent/stats', { params: { days } })
}

// 有调用记录的会话（轨迹页左栏）
export function listAgentConversations(limit = 50) {
  return http.get('/admin/agent/conversations', { params: { limit } })
}

// 某会话的完整时间线（轨迹页右栏）
export function getTimeline(conversationId) {
  return http.get(`/admin/agent/conversations/${conversationId}/timeline`)
}
