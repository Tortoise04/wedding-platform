<template>
  <div class="adm-page">
    <el-tabs v-model="tab" class="console-tabs">
      <!-- ================= 对话列表 ================= -->
      <el-tab-pane label="对话" name="turns">
        <div class="adm-head">
          <p class="adm-sub">
            共 <em>{{ total }}</em> 次调用 · 最近 {{ days }} 天 · 今日 {{ stats.todayCount || 0 }} 次
          </p>
          <div class="adm-actions">
            <el-input v-model="filters.keyword" size="small" placeholder="搜问题关键字" clearable
                      style="width: 170px" @keyup.enter="reload" @clear="reload" />
            <el-select v-model="filters.role" size="small" placeholder="角色" clearable style="width: 100px" @change="reload">
              <el-option label="用户" value="USER" />
              <el-option label="商家" value="MERCHANT" />
              <el-option label="管理员" value="ADMIN" />
            </el-select>
            <el-select v-model="filters.success" size="small" placeholder="结果" clearable style="width: 96px" @change="reload">
              <el-option label="成功" :value="true" />
              <el-option label="失败" :value="false" />
            </el-select>
            <el-date-picker v-model="filters.range" size="small" type="daterange" value-format="YYYY-MM-DD"
                            start-placeholder="开始" end-placeholder="结束" style="width: 210px" @change="reload" />
            <el-button size="small" @click="reload">查询</el-button>
          </div>
        </div>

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
              <el-table-column label="时间" width="155">
                <template #default="s"><span class="adm-mono">{{ fmt(s.row.createdAt) }}</span></template>
              </el-table-column>
              <el-table-column label="谁在问" width="150">
                <template #default="s">
                  <span class="role-dot" :class="'r-' + (s.row.role || 'UNKNOWN')"></span>
                  {{ s.row.username || ('#' + s.row.userId) }}
                  <span class="adm-tag">{{ roleText(s.row.role) }}</span>
                </template>
              </el-table-column>
              <el-table-column label="问题" min-width="260">
                <template #default="s"><div class="adm-two-line">{{ s.row.question || '（空）' }}</div></template>
              </el-table-column>
              <el-table-column label="耗时" width="86" align="right">
                <template #default="s"><span class="adm-mono">{{ s.row.latencyMs }}ms</span></template>
              </el-table-column>
              <el-table-column label="token" width="86" align="right">
                <template #default="s"><span class="adm-mono">{{ s.row.totalTokens || '—' }}</span></template>
              </el-table-column>
              <el-table-column label="结果" width="76">
                <template #default="s">
                  <span class="ok-dot" :class="{ bad: !s.row.success }"></span>{{ s.row.success ? '成功' : '失败' }}
                </template>
              </el-table-column>
              <el-table-column label="操作" width="120" fixed="right">
                <template #default="s">
                  <el-button link type="primary" size="small" @click="openDetail(s.row.id)">详情</el-button>
                  <el-button v-if="s.row.conversationId" link size="small"
                             @click="openTimeline(s.row.conversationId)">时间线</el-button>
                </template>
              </el-table-column>
            </el-table>

            <div class="pager">
              <el-pagination background layout="prev, pager, next, total" :total="total"
                             :page-size="size" :current-page="page + 1" @current-change="onPage" />
            </div>
          </template>
        </section>
      </el-tab-pane>

      <!-- ================= 轨迹（时间线） ================= -->
      <el-tab-pane label="轨迹" name="timeline">
        <div class="tl-wrap">
          <!-- 左：会话 -->
          <aside class="tl-side">
            <div class="tl-side-head">
              <el-input v-model="convKeyword" size="small" placeholder="搜会话 / 用户" clearable />
            </div>
            <div class="tl-conv" v-for="c in filteredConvs" :key="c.id"
                 :class="{ on: c.id === currentConv }" @click="openTimeline(c.id)">
              <div class="tc-top">
                <span class="role-dot" :class="'r-' + (c.role || 'UNKNOWN')"></span>
                <span class="tc-title">{{ c.title || '未命名会话' }}</span>
              </div>
              <div class="tc-meta">
                {{ c.username || ('#' + c.userId) }} · {{ c.turnCount }} 次 · {{ fmt(c.updatedAt) }}
              </div>
            </div>
            <p v-if="!filteredConvs.length" class="tl-empty">没有匹配的会话</p>
          </aside>

          <!-- 右：时间线 -->
          <section class="tl-main">
            <div v-if="!timeline" class="tl-empty-big">左边选一个会话，看它从头到尾发生了什么</div>

            <template v-else>
              <header class="tl-head">
                <h3>{{ timeline.title || '未命名会话' }}</h3>
                <p class="tl-head-meta">
                  {{ timeline.username }} · {{ roleText(timeline.role) }} · 共 {{ timeline.turns.length }} 次调用
                  <span v-if="slowOnly"> · 只看 &gt;{{ slowMs }}ms</span>
                </p>
                <div class="tl-filters">
                  <el-checkbox v-model="slowOnly" size="small">只看慢调用</el-checkbox>
                  <el-checkbox v-model="failOnly" size="small">只看失败</el-checkbox>
                  <span class="tl-hint">点每一轮展开检索与 prompt</span>
                </div>
              </header>

              <div class="timeline">
                <div class="tl-item" v-for="(t, i) in visibleTurns" :key="t.turn.id">
                  <div class="tl-axis">
                    <span class="tl-dot" :class="{ bad: !t.turn.success }"></span>
                    <span class="tl-time">{{ fmtTime(t.turn.createdAt) }}</span>
                  </div>

                  <div class="tl-card">
                    <div class="tl-row">
                      <span class="tl-call">#{{ i + 1 }}</span>
                      <span class="tl-q">{{ t.turn.question || '（空）' }}</span>
                      <span class="tl-latency">{{ t.turn.latencyMs }}ms</span>
                      <span class="tl-token">{{ t.turn.totalTokens || '—' }} tok</span>
                    </div>
                    <!-- 耗时条：相对本会话最慢一次 -->
                    <div class="tl-bar"><i :style="{ width: barWidth(t.turn.latencyMs) }"></i></div>

                    <div class="tl-steps" v-if="t.trace && t.trace.steps">
                      <span class="step-chip" v-for="s in t.trace.steps" :key="s.name">
                        {{ s.name }} <b>{{ s.ms }}ms</b>
                      </span>
                    </div>

                    <el-collapse class="tl-more">
                      <el-collapse-item :title="'展开这一轮（回答 / 检索 ' + (t.trace ? (t.trace.chunks || []).length : 0) + ' 条候选 / prompt）'" :name="t.turn.id">
                        <p class="tl-answer">{{ t.turn.answerDigest }}</p>
                        <template v-if="t.trace">
                          <div class="sub-title" v-if="t.trace.memory && t.trace.memory.length">跨会话记忆</div>
                          <p class="tl-text" v-for="(m, k) in t.trace.memory" :key="k">{{ m }}</p>

                          <div class="sub-title">用户画像</div>
                          <p class="tl-text">{{ t.trace.userProfile || '（无）' }}</p>

                          <div class="sub-title">检索候选</div>
                          <el-table :data="t.trace.chunks" size="small" max-height="220">
                            <el-table-column label="#" width="56">
                              <template #default="s">{{ s.row.used ? '[' + s.row.index + ']' : '候选' }}</template>
                            </el-table-column>
                            <el-table-column label="来源" width="140">
                              <template #default="s">{{ s.row.sourceType }}#{{ s.row.sourceId }}</template>
                            </el-table-column>
                            <el-table-column label="分数" width="64" align="right" prop="score" />
                            <el-table-column label="标题" prop="title" show-overflow-tooltip />
                          </el-table>

                          <div class="sub-title" v-if="t.trace.prompt">prompt（{{ t.trace.promptChars }} 字）</div>
                          <pre class="tl-prompt" v-if="t.trace.prompt">{{ t.trace.prompt }}</pre>
                        </template>
                        <p v-else class="tl-text">这一轮没有留轨迹（当时未开启 debug）。</p>
                      </el-collapse-item>
                    </el-collapse>
                  </div>
                </div>

                <p v-if="!visibleTurns.length" class="tl-empty">当前筛选下没有调用</p>
              </div>
            </template>
          </section>
        </div>
      </el-tab-pane>

      <!-- ================= 统计 ================= -->
      <el-tab-pane label="统计" name="stats">
        <div class="stat-row">
          <div class="stat-card" v-for="c in cards" :key="c.label">
            <span class="stat-label">{{ c.label }}</span>
            <strong class="stat-value">{{ c.value }}</strong>
            <span class="stat-hint">{{ c.hint }}</span>
          </div>
        </div>

        <section class="adm-panel stat-panel">
          <h3 class="stat-title">角色分布 · 最近 {{ days }} 天</h3>
          <div class="role-bars">
            <div class="role-bar" v-for="(n, r) in stats.byRole" :key="r">
              <span class="rb-name">{{ roleText(r) }}</span>
              <div class="rb-track"><i :style="{ width: roleWidth(n) }"></i></div>
              <span class="rb-num">{{ n }} 次</span>
            </div>
            <p v-if="!stats.byRole || !Object.keys(stats.byRole).length" class="tl-empty">暂无数据</p>
          </div>
          <p class="stat-note">统计只覆盖「最近 {{ days }} 天」的调用；token 取自模型返回的 usage，历史数据可能为空。</p>
        </section>
      </el-tab-pane>
    </el-tabs>

    <!-- 详情抽屉（保留：单条调用的完整字段） -->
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
import { getAgentStats, getTimeline, getTurn, listAgentConversations, listTurns } from '@/api/adminAgent'

const tab = ref('turns')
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

// 轨迹页
const conversations = ref([])
const convKeyword = ref('')
const currentConv = ref(null)
const timeline = ref(null)
const slowOnly = ref(false)
const failOnly = ref(false)
const slowMs = 2000

const cards = computed(() => [
  { label: '最近 7 天调用', value: stats.value.total ?? 0, hint: `今日 ${stats.value.todayCount ?? 0} 次` },
  { label: '成功率', value: (stats.value.successRate ?? 0) + '%', hint: `失败 ${stats.value.failures ?? 0} 次` },
  { label: '平均耗时', value: (stats.value.avgLatencyMs ?? 0) + 'ms', hint: '检索 + 模型' },
  { label: 'token 合计', value: stats.value.totalTokens ?? 0, hint: '按模型 usage 累计' }
])

const filteredConvs = computed(() => {
  const kw = convKeyword.value.trim()
  if (!kw) return conversations.value
  return conversations.value.filter(c =>
    (c.title || '').includes(kw) || (c.username || '').includes(kw) || String(c.userId).includes(kw)
  )
})

const visibleTurns = computed(() => {
  const turns = timeline.value?.turns || []
  return turns.filter(t => {
    if (slowOnly.value && (t.turn.latencyMs || 0) < slowMs) return false
    if (failOnly.value && t.turn.success) return false
    return true
  })
})

const maxLatency = computed(() =>
  Math.max(1, ...(timeline.value?.turns || []).map(t => t.turn.latencyMs || 0))
)

function barWidth(ms) {
  const pct = Math.max(4, Math.round(((ms || 0) / maxLatency.value) * 100))
  return pct + '%'
}

function roleWidth(n) {
  const max = Math.max(1, ...Object.values(stats.value.byRole || {}))
  return Math.max(4, Math.round((n / max) * 100)) + '%'
}

function roleText(role) {
  return ({ USER: '用户', MERCHANT: '商家', ADMIN: '管理员' })[role] || role || '未知'
}

function fmt(t) {
  if (!t) return '—'
  return String(t).replace('T', ' ').slice(0, 19)
}

// 时间线里时间只显示时分，避免每行都占两行
function fmtTime(t) {
  if (!t) return ''
  const s = String(t).replace('T', ' ')
  return s.length >= 16 ? s.slice(11, 16) : s
}

async function load() {
  loading.value = true
  error.value = ''
  try {
    const data = await listTurns({
      page: page.value,
      size: size.value,
      keyword: filters.keyword || undefined,
      role: filters.role || undefined,
      success: filters.success === '' ? undefined : filters.success,
      from: filters.range?.[0] || undefined,
      to: filters.range?.[1] || undefined
    })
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

async function loadConversations() {
  try {
    conversations.value = await listAgentConversations(50)
  } catch (e) {
    conversations.value = []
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

// 从列表点「时间线」：切到轨迹页并选中该会话
async function openTimeline(conversationId) {
  tab.value = 'timeline'
  await openConv(conversationId)
}

async function openConv(id) {
  currentConv.value = id
  timeline.value = null
  try {
    timeline.value = await getTimeline(id)
  } catch (e) {
    timeline.value = null
  }
}

onMounted(() => {
  load()
  loadStats()
  loadConversations()
})
</script>

<style scoped>
.console-tabs :deep(.el-tabs__header) { margin-bottom: 14px; }

/* ===== 统计 ===== */
.stat-row { display: grid; grid-template-columns: repeat(4, 1fr); gap: 14px; margin-bottom: 18px; }
.stat-card {
  display: flex; flex-direction: column; gap: 4px; padding: 16px 18px;
  background: var(--surface); border: 1px solid var(--border); border-radius: var(--radius);
}
.stat-label { font-size: var(--fs-xs); color: var(--ink-faint); }
.stat-value { font-size: 26px; line-height: 1.2; color: var(--ink); }
.stat-hint { font-size: var(--fs-xs); color: var(--ink-faint); }
.stat-panel { padding: 18px 20px; }
.stat-title { margin: 0 0 14px; font-size: var(--fs-sm); color: var(--ink); }
.role-bar { display: grid; grid-template-columns: 70px 1fr 80px; gap: 12px; align-items: center; margin-bottom: 10px; }
.rb-name { font-size: var(--fs-xs); color: var(--ink-soft); }
.rb-track { height: 10px; background: var(--bg-deep); border-radius: var(--radius-pill); overflow: hidden; }
.rb-track i { display: block; height: 100%; background: linear-gradient(90deg, var(--rose-300), var(--rose-500)); border-radius: var(--radius-pill); }
.rb-num { font-size: var(--fs-xs); color: var(--ink-faint); text-align: right; }
.stat-note { margin: 14px 0 0; font-size: var(--fs-xs); color: var(--ink-faint); }

/* ===== 对话表 ===== */
.role-dot { display: inline-block; width: 7px; height: 7px; border-radius: 50%; margin-right: 5px; background: var(--ink-faint); }
.role-dot.r-USER { background: #6aa9d8; }
.role-dot.r-MERCHANT { background: #c99a3f; }
.role-dot.r-ADMIN { background: var(--rose-500); }
.ok-dot { display: inline-block; width: 7px; height: 7px; border-radius: 50%; margin-right: 5px; background: #4caf7d; }
.ok-dot.bad { background: #d9534f; }
.pager { display: flex; justify-content: flex-end; padding: 14px 4px 4px; }

/* ===== 轨迹页 ===== */
.tl-wrap { display: grid; grid-template-columns: 280px 1fr; gap: 16px; align-items: start; }
.tl-side {
  background: var(--surface); border: 1px solid var(--border); border-radius: var(--radius);
  padding: 12px; max-height: 640px; overflow: auto;
}
.tl-side-head { margin-bottom: 10px; }
.tl-conv { padding: 9px 10px; border-radius: var(--radius-sm); cursor: pointer; border: 1px solid transparent; }
.tl-conv:hover { background: var(--bg); }
.tl-conv.on { background: var(--rose-50); border-color: var(--rose-200); }
.tc-top { display: flex; align-items: center; gap: 6px; }
.tc-title { font-size: var(--fs-sm); color: var(--ink); font-weight: 600; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.tc-meta { font-size: var(--fs-xs); color: var(--ink-faint); margin-top: 2px; }

.tl-main { min-width: 0; }
.tl-head { margin-bottom: 12px; }
.tl-head h3 { margin: 0; font-size: var(--fs-lg); color: var(--ink); }
.tl-head-meta { margin: 4px 0 8px; font-size: var(--fs-xs); color: var(--ink-faint); }
.tl-filters { display: flex; align-items: center; gap: 16px; }
.tl-hint { font-size: var(--fs-xs); color: var(--ink-faint); }
.tl-empty { text-align: center; font-size: var(--fs-xs); color: var(--ink-faint); padding: 20px 0; }
.tl-empty-big { text-align: center; color: var(--ink-faint); font-size: var(--fs-sm); padding: 80px 0; }

.timeline { position: relative; padding-left: 6px; }
.tl-item { display: grid; grid-template-columns: 64px 1fr; gap: 12px; margin-bottom: 14px; }
.tl-axis { display: flex; flex-direction: column; align-items: center; padding-top: 14px; }
.tl-dot { width: 9px; height: 9px; border-radius: 50%; background: var(--rose-500); }
.tl-dot.bad { background: #d9534f; }
.tl-time { margin-top: 6px; font-size: 11px; color: var(--ink-faint); }
.tl-card {
  background: var(--surface); border: 1px solid var(--border); border-radius: var(--radius);
  padding: 12px 14px; min-width: 0;
}
.tl-row { display: flex; align-items: baseline; gap: 8px; }
.tl-call { font-size: var(--fs-xs); color: var(--rose-600); font-weight: 600; }
.tl-q { flex: 1; font-size: var(--fs-sm); color: var(--ink); font-weight: 600; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.tl-latency { font-size: var(--fs-xs); color: var(--ink-soft); }
.tl-token { font-size: var(--fs-xs); color: var(--ink-faint); }
.tl-bar { margin: 8px 0 10px; height: 6px; background: var(--bg-deep); border-radius: var(--radius-pill); overflow: hidden; }
.tl-bar i { display: block; height: 100%; background: linear-gradient(90deg, var(--rose-200), var(--rose-500)); border-radius: var(--radius-pill); }
.tl-steps { display: flex; flex-wrap: wrap; gap: 6px; }
.step-chip {
  padding: 2px 8px; border-radius: var(--radius-pill); background: var(--bg);
  border: 1px solid var(--border); font-size: 11px; color: var(--ink-soft);
}
.step-chip b { color: var(--rose-600); font-weight: 600; margin-left: 4px; }
.tl-more { margin-top: 10px; }
.tl-answer { margin: 0 0 10px; font-size: var(--fs-sm); color: var(--ink-soft); line-height: var(--lh-body); white-space: pre-wrap; }
.sub-title { margin: 12px 0 6px; font-size: var(--fs-xs); color: var(--ink); font-weight: 600; }
.tl-text { margin: 0 0 6px; font-size: var(--fs-xs); color: var(--ink-soft); line-height: 1.6; }
.tl-prompt {
  max-height: 220px; overflow: auto; margin: 0; padding: 10px; background: var(--bg-deep);
  border-radius: var(--radius-sm); font-size: 11px; line-height: 1.5; white-space: pre-wrap; word-break: break-word;
}

/* ===== 详情抽屉 ===== */
.detail { display: flex; flex-direction: column; gap: 18px; }
.d-head { padding-bottom: 12px; border-bottom: 1px solid var(--border); }
.d-q { margin: 0 0 8px; font-size: var(--fs-lg); color: var(--ink); font-weight: 600; }
.d-meta { display: flex; flex-wrap: wrap; gap: 12px; font-size: var(--fs-xs); color: var(--ink-faint); }
.d-meta .ok { color: #2f855a; }
.d-meta .bad { color: #c53030; }
.d-answer { margin: 10px 0 0; font-size: var(--fs-sm); color: var(--ink-soft); line-height: var(--lh-body); white-space: pre-wrap; }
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
  .tl-wrap { grid-template-columns: 1fr; }
}
</style>
