<template>
  <div class="adm-page">
    <el-tabs v-model="tab" class="console-tabs">
      <!-- ================= 会话（列表 + 时间线） ================= -->
      <el-tab-pane label="会话" name="sessions">
        <div class="tl-wrap">
          <!-- 左：会话列表（带筛选） -->
          <aside class="tl-side">
            <div class="tl-side-head">
              <el-input v-model="filters.keyword" size="small" placeholder="搜标题 / 用户 / 问题" clearable
                        @keyup.enter="loadConversations" @clear="loadConversations" />
              <div class="tl-side-filters">
                <el-select v-model="filters.role" size="small" placeholder="角色" clearable @change="loadConversations">
                  <el-option label="用户" value="USER" />
                  <el-option label="商家" value="MERCHANT" />
                  <el-option label="管理员" value="ADMIN" />
                </el-select>
                <el-date-picker v-model="filters.range" size="small" type="daterange" value-format="YYYY-MM-DD"
                                start-placeholder="开始" end-placeholder="结束" style="width: 100%"
                                @change="loadConversations" />
              </div>
              <el-checkbox v-model="filters.failedOnly" size="small" @change="loadConversations">只看有失败的会话</el-checkbox>
            </div>

            <div class="tl-conv" v-for="c in conversations" :key="c.id"
                 :class="{ on: c.id === currentConv }" @click="openConv(c.id)">
              <div class="tc-top">
                <span class="role-dot" :class="'r-' + (c.role || 'UNKNOWN')"></span>
                <span class="tc-title">{{ c.title || '未命名会话' }}</span>
                <span v-if="c.failCount" class="tc-fail">{{ c.failCount }} 失败</span>
              </div>
              <div class="tc-meta">
                {{ c.username || ('#' + c.userId) }} · {{ c.turnCount }} 次 · {{ fmt(c.lastAt || c.updatedAt) }}
              </div>
            </div>
            <p v-if="!conversations.length" class="tl-empty">没有匹配的会话</p>
          </aside>

          <!-- 右：时间线 -->
          <section class="tl-main">
            <div v-if="!timeline" class="tl-empty-big">左边选一个会话，看它从头到尾发生了什么</div>

            <template v-else>
              <header class="tl-head">
                <h3>{{ timeline.title || '未命名会话' }}</h3>
                <p class="tl-head-meta">
                  {{ timeline.username }} · {{ roleText(timeline.role) }} · 共 {{ timeline.turns.length }} 次调用
                </p>
                <div class="tl-filters">
                  <el-checkbox v-model="slowOnly" size="small">只看慢调用（&gt;{{ slowMs }}ms）</el-checkbox>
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
                          <template v-if="t.trace.tools && t.trace.tools.length">
                            <div class="sub-title">工具调用（模型自己决定）</div>
                            <div class="tool-row" v-for="(tc, k) in t.trace.tools" :key="k">
                              <span class="tool-name">{{ tc.name }}</span>
                              <span class="tool-args">{{ tc.args }}</span>
                              <span class="tool-ms">{{ tc.ms }}ms</span>
                              <span class="tool-digest">{{ tc.digest }}</span>
                            </div>
                          </template>
                          <div class="sub-title" v-if="t.trace.memory && t.trace.memory.length">跨会话记忆</div>
                          <p class="tl-text" v-for="(m, k) in t.trace.memory" :key="k">{{ m }}</p>

                          <div class="sub-title">用户画像</div>
                          <p class="tl-text">{{ t.trace.userProfile || '（无）' }}</p>

                          <div class="sub-title">检索候选（加粗为进 prompt 的）</div>
                          <el-table :data="t.trace.chunks" size="small" max-height="220">
                            <el-table-column label="#" width="56">
                              <template #default="s">
                                <b v-if="s.row.used" class="used">[{{ s.row.index }}]</b>
                                <span v-else class="cand">候选</span>
                              </template>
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
          <h3 class="stat-title">问题热词 · 最近 {{ days }} 天</h3>
          <div class="term-cloud">
            <span class="term" v-for="t in stats.topTerms || []" :key="t.term"
                  :style="{ fontSize: termSize(t.count) }">
              {{ t.term }}<i>{{ t.count }}</i>
            </span>
            <p v-if="!stats.topTerms || !stats.topTerms.length" class="tl-empty">暂无数据</p>
          </div>
          <p class="stat-note">热词从用户的提问里按 2-gram 切分统计，已过滤“怎么/什么/一下”等停用词；它反映“大家在问什么”。</p>

          <h3 class="stat-title" style="margin-top: 22px">角色分布</h3>
          <div class="role-bars">
            <div class="role-bar" v-for="(n, r) in stats.byRole" :key="r">
              <span class="rb-name">{{ roleText(r) }}</span>
              <div class="rb-track"><i :style="{ width: roleWidth(n) }"></i></div>
              <span class="rb-num">{{ n }} 次</span>
            </div>
            <p v-if="!stats.byRole || !Object.keys(stats.byRole).length" class="tl-empty">暂无数据</p>
          </div>
        </section>
      </el-tab-pane>
    </el-tabs>
  </div>
</template>

<script setup>
import { computed, onMounted, reactive, ref } from 'vue'
import { getAgentStats, getTimeline, listAgentConversations } from '@/api/adminAgent'

const tab = ref('sessions')
const days = 7
const stats = ref({})

const conversations = ref([])
const filters = reactive({ keyword: '', role: '', range: [], failedOnly: false })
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
  return Math.max(4, Math.round(((ms || 0) / maxLatency.value) * 100)) + '%'
}

function roleWidth(n) {
  const max = Math.max(1, ...Object.values(stats.value.byRole || {}))
  return Math.max(4, Math.round((n / max) * 100)) + '%'
}

function termSize(n) {
  const max = Math.max(1, ...(stats.value.topTerms || []).map(t => t.count))
  return (12 + Math.round((n / max) * 8)) + 'px'
}

function roleText(role) {
  return ({ USER: '用户', MERCHANT: '商家', ADMIN: '管理员' })[role] || role || '未知'
}

function fmt(t) {
  if (!t) return '—'
  return String(t).replace('T', ' ').slice(0, 19)
}

function fmtTime(t) {
  if (!t) return ''
  const s = String(t).replace('T', ' ')
  return s.length >= 16 ? s.slice(11, 16) : s
}

async function loadConversations() {
  try {
    // 参数必须整包是顶层 query（limit/keyword/role/from/to/failedOnly）：
    // api/adminAgent.js 负责把对象铺进 params，日期由 value-format 保证是 YYYY-MM-DD。
    // 清空筛选后各字段为 undefined，axios 会省略它们，自然回到全量会话。
    conversations.value = await listAgentConversations({
      limit: 50,
      keyword: filters.keyword || undefined,
      role: filters.role || undefined,
      from: filters.range?.[0] || undefined,
      to: filters.range?.[1] || undefined,
      failedOnly: filters.failedOnly || undefined
    })
    // 当前选中的会话被筛掉时，清空右栏
    if (currentConv.value && !conversations.value.some(c => c.id === currentConv.value)) {
      currentConv.value = null
      timeline.value = null
    }
  } catch (e) {
    conversations.value = []
  }
}

async function loadStats() {
  try {
    stats.value = await getAgentStats(days)
  } catch (e) {
    stats.value = {}
  }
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
  loadConversations()
  loadStats()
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
.term-cloud { display: flex; flex-wrap: wrap; gap: 10px; align-items: baseline; }
.term {
  display: inline-flex; align-items: baseline; gap: 4px;
  padding: 4px 12px; border-radius: var(--radius-pill);
  background: var(--rose-50); color: var(--rose-600); border: 1px solid var(--rose-100);
}
.term i { font-style: normal; font-size: 11px; color: var(--ink-faint); }
.stat-note { margin: 14px 0 0; font-size: var(--fs-xs); color: var(--ink-faint); }

.role-bar { display: grid; grid-template-columns: 70px 1fr 80px; gap: 12px; align-items: center; margin-bottom: 10px; }
.rb-name { font-size: var(--fs-xs); color: var(--ink-soft); }
.rb-track { height: 10px; background: var(--bg-deep); border-radius: var(--radius-pill); overflow: hidden; }
.rb-track i { display: block; height: 100%; background: linear-gradient(90deg, var(--rose-300), var(--rose-500)); border-radius: var(--radius-pill); }
.rb-num { font-size: var(--fs-xs); color: var(--ink-faint); text-align: right; }

/* ===== 轨迹 ===== */
.role-dot { display: inline-block; width: 7px; height: 7px; border-radius: 50%; margin-right: 5px; background: var(--ink-faint); }
.role-dot.r-USER { background: #6aa9d8; }
.role-dot.r-MERCHANT { background: #c99a3f; }
.role-dot.r-ADMIN { background: var(--rose-500); }

.tl-wrap { display: grid; grid-template-columns: 300px 1fr; gap: 16px; align-items: start; }
.tl-side {
  background: var(--surface); border: 1px solid var(--border); border-radius: var(--radius);
  padding: 12px; max-height: 660px; overflow: auto;
}
.tl-side-head { display: flex; flex-direction: column; gap: 8px; margin-bottom: 10px; }
.tl-side-filters { display: flex; gap: 6px; }
.tl-side-filters .el-select { width: 90px; flex: none; }
.tl-conv { padding: 9px 10px; border-radius: var(--radius-sm); cursor: pointer; border: 1px solid transparent; }
.tl-conv:hover { background: var(--bg); }
.tl-conv.on { background: var(--rose-50); border-color: var(--rose-200); }
.tc-top { display: flex; align-items: center; gap: 6px; }
.tc-title { font-size: var(--fs-sm); color: var(--ink); font-weight: 600; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.tc-fail { margin-left: auto; flex: none; font-size: 10px; color: #c53030; background: #fdecec; border-radius: var(--radius-pill); padding: 1px 6px; }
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
.used { color: var(--rose-600); }
.cand { color: var(--ink-faint); }

@media (max-width: 1100px) {
  .stat-row { grid-template-columns: repeat(2, 1fr); }
  .tl-wrap { grid-template-columns: 1fr; }
}

.tool-row { display: flex; align-items: baseline; gap: 8px; font-size: 11px; padding: 2px 0; flex-wrap: wrap; }
.tool-name { color: var(--rose-600); font-weight: 600; }
.tool-args { color: var(--ink-soft); }
.tool-ms { color: var(--ink-faint); }
.tool-digest { color: var(--ink-faint); }
</style>
