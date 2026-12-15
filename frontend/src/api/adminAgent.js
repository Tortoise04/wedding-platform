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
// 筛选条件（limit/keyword/role/from/to/failedOnly）都必须是顶层 query 参数。
// 注意不要把整个对象再包一层传进来：axios 会把 `limit={...}` 序列化成 `limit[limit]=...`，
// 后端只认顶层参数，结果就是所有筛选条件静默失效（R-15）。
export function listAgentConversations(params = {}) {
  return http.get('/admin/agent/conversations', { params: { limit: 50, ...params } })
}

// 某会话的完整时间线（轨迹页右栏）
export function getTimeline(conversationId) {
  return http.get(`/admin/agent/conversations/${conversationId}/timeline`)
}
