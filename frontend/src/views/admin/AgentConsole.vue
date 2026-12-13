<template>
  <div class="adm-page">
    <!-- 顶部统计 -->
    <div class="stat-row">
      <div class="stat-card" v-for="c in cards" :key="c.label">
        <span class="stat-label">{{ c.label }}</span>
        <strong class="stat-value">{{ c.value }}</strong>
        <span class="stat-hint">{{ c.hint }}</span>
      </div>
    </div>

    <!-- 筛选 -->
    <div class="adm-head">
      <p class="adm-sub">
        共 <em>{{ total }}</em> 次调用 · 最近 {{ days }} 天
        <span v-if="stats.byRole && Object.keys(stats.byRole).length">
          · 角色分布：
          <span v-for="(n, r) in stats.byRole" :key="r" class="role-chip">{{ roleText(r) }} {{ n }}</span>
        </span>
      </p>
      <div class="adm-actions">
        <el-input v-model="filters.keyword" size="small" placeholder="搜问题关键字" clearable
                  style="width: 180px" @keyup.enter="reload" @clear="reload" />
        <el-select v-model="filters.role" size="small" placeholder="角色" clearable style="width: 110px" @change="reload">
          <el-option label="用户" value="USER" />
          <el-option label="商家" value="MERCHANT" />
          <el-option label="管理员" value="ADMIN" />
        </el-select>
        <el-select v-model="filters.success" size="small" placeholder="结果" clearable style="width: 100px" @change="reload">
          <el-option label="成功" :value="true" />
          <el-option label="失败" :value="false" />
        </el-select>
        <el-date-picker v-model="filters.range" size="small" type="daterange" value-format="YYYY-MM-DD"
                        start-placeholder="开始" end-placeholder="结束" style="width: 220px" @change="reload" />
        <el-button size="small" @click="reload">查询</el-button>
      </div>
    </div>

    <!-- 列表 -->
    <section class="adm-panel">
      <div v-if="loading && !list.length" class="adm-skel"><i></i><i></i><i></i><i></i></div>

      <div v-else-if="error" class="adm-state">
        <span class="adm-state-ico">!</span>
        <p class="adm-state-title">调用记录没能加载</p>
        <p class="adm-state-desc">{{ error }}</p>
        <el-button size="small" @click="load">重新加载</el-button>
      </div>

      <div v-else-if="!list.length" class="adm-state">
        <span class="adm-state-ico">◇</span>
        <p class="adm-state-title">还没有调用记录</p>
        <p class="adm-state-desc">小缘被使用后，这里会出现每一次问答的耗时、token 与轨迹。</p>
      </div>

      <template v-else>
        <el-table v-loading="loading" :data="list">
          <el-table-column label="时间" width="160">
            <template #default="s"><span class="adm-mono">{{ fmt(s.row.createdAt) }}</span></template>
          </el-table-column>
          <el-table-column label="谁在问" width="150">
            <template #default="s">
              <span class="role-dot" :class="'r-' + (s.row.role || 'UNKNOWN')"></span>
              {{ s.row.username || ('#' + s.row.userId) }}
              <span class="adm-tag">{{ roleText(s.row.role) }}</span>
            </template>
          </el-table-column>
          <el-table-column label="问题" min-width="280">
            <template #default="s">
              <div class="adm-two-line">{{ s.row.question || '（空）' }}</div>
            </template>
          </el-table-column>
          <el-table-column label="耗时" width="90" align="right">
            <template #default="s"><span class="adm-mono">{{ s.row.latencyMs }}ms</span></template>
          </el-table-column>
          <el-table-column label="token" width="90" align="right">
            <template #default="s"><span class="adm-mono">{{ s.row.totalTokens || '—' }}</span></template>
          </el-table-column>
          <el-table-column label="结果" width="80">
            <template #default="s">
              <span class="ok-dot" :class="{ bad: !s.row.success }"></span>{{ s.row.success ? '成功' : '失败' }}
            </template>
          </el-table-column>
          <el-table-column label="轨迹" width="80">
            <template #default="s">
              <span v-if="s.row.hasTrace" class="has-trace">有</span>
              <span v-else class="no-trace">—</span>
            </template>
          </el-table-column>
          <el-table-column label="操作" width="90" fixed="right">
            <template #default="s">
              <el-button link type="primary" size="small" @click="openDetail(s.row.id)">查看</el-button>
            </template>
          </el-table-column>
        </el-table>

        <div class="pager">
          <el-pagination background layout="prev, pager, next, total" :total="total"
                         :page-size="size" :current-page="page + 1" @current-change="onPage" />
        </div>
      </template>
    </section>

    <!-- 详情抽屉 -->
    <el-drawer v-model="drawer" title="小缘 · 一次调用的全貌" size="720px" @closed="detail = null">
      <div v-if="detail" class="detail">
        <section class="d-head">
          <p class="d-q">{{ detail.turn.question || '（空问题）' }}</p>
          <div class="d-meta">
            <span>{{ detail.turn.username }} · {{ roleText(detail.turn.role) }}</span>
            <span>{{ fmt(detail.turn.createdAt) }}</span>
            <span>耗时 {{ detail.turn.latencyMs }}ms</span>
            <span>token {{ detail.turn.totalTokens || '—' }}</span>
            <span>{{ detail.turn.model || '—' }}</span>
            <span :class="detail.turn.success ? 'ok' : 'bad'">{{ detail.turn.success ? '成功' : '失败' }}</span>
          </div>
          <p class="d-answer">{{ detail.turn.answerDigest }}</p>
        </section>

        <template v-if="detail.trace">
          <section class="d-block">
            <h3>执行步骤</h3>
            <div class="step" v-for="s in detail.trace.steps" :key="s.name">
              <span class="s-name">{{ s.name }}</span>
              <span class="s-ms">{{ s.ms }}ms</span>
              <span class="s-detail">{{ s.detail }}</span>
            </div>
          </section>

          <section class="d-block" v-if="detail.trace.chunks && detail.trace.chunks.length">
            <h3>检索候选（{{ detail.trace.chunks.length }} 条，进 prompt {{ usedCount }} 条）</h3>
            <el-table :data="detail.trace.chunks" size="small" max-height="260">
              <el-table-column label="#" width="60">
                <template #default="s">{{ s.row.used ? '[' + s.row.index + ']' : '候选' }}</template>
              </el-table-column>
              <el-table-column label="来源" width="150">
                <template #default="s">{{ s.row.sourceType }}#{{ s.row.sourceId }}</template>
              </el-table-column>
              <el-table-column label="分数" width="70" align="right" prop="score" />
              <el-table-column label="标题" prop="title" show-overflow-tooltip />
            </el-table>
          </section>

          <section class="d-block" v-if="detail.trace.memory && detail.trace.memory.length">
            <h3>注入的跨会话记忆</h3>
            <p class="d-text" v-for="(m, i) in detail.trace.memory" :key="i">{{ m }}</p>
          </section>

          <section class="d-block">
            <h3>注入的用户画像</h3>
            <p class="d-text">{{ detail.trace.userProfile || '（无）' }}</p>
          </section>

          <section class="d-block" v-if="detail.trace.prompt">
            <h3>拼好的 prompt（{{ detail.trace.promptChars }} 字）</h3>
            <pre class="d-prompt">{{ detail.trace.prompt }}</pre>
          </section>
        </template>

        <section class="d-block" v-else>
          <h3>轨迹</h3>
          <p class="d-text">这次调用没有留轨迹（当时未开启 debug）。</p>
        </section>

        <section class="d-block" v-if="detail.context && detail.context.length">
          <h3>会话上下文（最近 {{ detail.context.length }} 条）</h3>
          <p class="d-msg" v-for="(m, i) in detail.context" :key="i" :class="m.role">
            <b>{{ m.role === 'user' ? '用户' : '小缘' }}</b>：{{ m.content }}
          </p>
        </section>
      </div>
    </el-drawer>
  </div>
</template>

<script setup>
import { computed, onMounted, reactive, ref } from 'vue'
import { getAgentStats, getTurn, listTurns } from '@/api/adminAgent'

const loading = ref(false)
const error = ref('')
const list = ref([])
const total = ref(0)
const page = ref(0)
const size = ref(20)
const days = 7

const stats = ref({})
const drawer = ref(false)
const detail = ref(null)

const filters = reactive({ keyword: '', role: '', success: '', range: [] })

const cards = computed(() => [
  { label: '最近 7 天调用', value: stats.value.total ?? 0, hint: `今日 ${stats.value.todayCount ?? 0} 次` },
  { label: '成功率', value: (stats.value.successRate ?? 0) + '%', hint: `失败 ${stats.value.failures ?? 0} 次` },
  { label: '平均耗时', value: (stats.value.avgLatencyMs ?? 0) + 'ms', hint: '检索 + 模型' },
  { label: 'token 合计', value: stats.value.totalTokens ?? 0, hint: '按模型 usage 累计' }
])

const usedCount = computed(() => (detail.value?.trace?.chunks || []).filter(c => c.used).length)

function roleText(role) {
  return ({ USER: '用户', MERCHANT: '商家', ADMIN: '管理员' })[role] || role || '未知'
}

function fmt(t) {
  if (!t) return '—'
  return String(t).replace('T', ' ').slice(0, 19)
}

async function load() {
  loading.value = true
  error.value = ''
  try {
    const params = {
      page: page.value,
      size: size.value,
      keyword: filters.keyword || undefined,
      role: filters.role || undefined,
      success: filters.success === '' ? undefined : filters.success,
      from: filters.range?.[0] || undefined,
      to: filters.range?.[1] || undefined
    }
    const data = await listTurns(params)
    list.value = data.list || []
    total.value = data.total || 0
  } catch (e) {
    error.value = e?.message || '加载失败'
  } finally {
    loading.value = false
  }
}

async function loadStats() {
  try {
    stats.value = await getAgentStats(days)
  } catch (e) {
    stats.value = {}
  }
}

function reload() {
  page.value = 0
  load()
  loadStats()
}

function onPage(p) {
  page.value = p - 1
  load()
}

async function openDetail(id) {
  drawer.value = true
  detail.value = null
  try {
    detail.value = await getTurn(id)
  } catch (e) {
    detail.value = null
  }
}

onMounted(() => {
  load()
  loadStats()
})
</script>

<style scoped>
.stat-row { display: grid; grid-template-columns: repeat(4, 1fr); gap: 14px; margin-bottom: 18px; }
.stat-card {
  display: flex; flex-direction: column; gap: 4px; padding: 16px 18px;
  background: var(--surface); border: 1px solid var(--border); border-radius: var(--radius);
}
.stat-label { font-size: var(--fs-xs); color: var(--ink-faint); }
.stat-value { font-size: 26px; line-height: 1.2; color: var(--ink); }
.stat-hint { font-size: var(--fs-xs); color: var(--ink-faint); }

.role-chip { margin-left: 6px; padding: 1px 6px; border-radius: var(--radius-pill); background: var(--rose-50); color: var(--rose-600); font-size: var(--fs-xs); }
.role-dot { display: inline-block; width: 7px; height: 7px; border-radius: 50%; margin-right: 5px; background: var(--ink-faint); }
.role-dot.r-USER { background: #6aa9d8; }
.role-dot.r-MERCHANT { background: #c99a3f; }
.role-dot.r-ADMIN { background: var(--rose-500); }
.ok-dot { display: inline-block; width: 7px; height: 7px; border-radius: 50%; margin-right: 5px; background: #4caf7d; }
.ok-dot.bad { background: #d9534f; }
.has-trace { color: var(--rose-600); font-weight: 600; }
.no-trace { color: var(--ink-faint); }
.pager { display: flex; justify-content: flex-end; padding: 14px 4px 4px; }

.detail { display: flex; flex-direction: column; gap: 18px; }
.d-head { padding-bottom: 12px; border-bottom: 1px solid var(--border); }
.d-q { margin: 0 0 8px; font-size: var(--fs-lg); color: var(--ink); font-weight: 600; }
.d-meta { display: flex; flex-wrap: wrap; gap: 12px; font-size: var(--fs-xs); color: var(--ink-faint); }
.d-meta .ok { color: #2f855a; }
.d-meta .bad { color: #c53030; }
.d-answer { margin: 10px 0 0; font-size: var(--fs-sm); color: var(--ink-soft); line-height: var(--lh-body); }
.d-block h3 { margin: 0 0 8px; font-size: var(--fs-sm); color: var(--ink); }
.step { display: grid; grid-template-columns: 90px 64px 1fr; gap: 8px; font-size: var(--fs-xs); padding: 5px 0; border-bottom: 1px dotted var(--border); }
.s-name { color: var(--ink); font-weight: 600; }
.s-ms { color: var(--rose-600); text-align: right; }
.s-detail { color: var(--ink-soft); }
.d-text { margin: 0 0 6px; font-size: var(--fs-sm); color: var(--ink-soft); line-height: var(--lh-body); }
.d-prompt {
  max-height: 260px; overflow: auto; margin: 0; padding: 10px; background: var(--bg-deep);
  border-radius: var(--radius-sm); font-size: 11px; line-height: 1.5; white-space: pre-wrap; word-break: break-word;
}
.d-msg { margin: 0 0 6px; font-size: var(--fs-sm); color: var(--ink-soft); line-height: var(--lh-body); }
.d-msg.user b { color: #2b6cb0; }
.d-msg.assistant b { color: var(--rose-600); }

@media (max-width: 1100px) {
  .stat-row { grid-template-columns: repeat(2, 1fr); }
}
</style>
