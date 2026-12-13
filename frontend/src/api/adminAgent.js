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
