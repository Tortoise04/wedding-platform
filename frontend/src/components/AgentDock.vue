<template>
  <!-- 「小缘」浮窗：右下角一个按钮，点开是对话面板。
       没有登录时只给登录入口（对话接口要登录），不假装能聊。 -->
  <div v-if="!hidden" class="agent-dock">
    <transition name="agent-panel">
      <section v-if="open" class="panel" role="dialog" aria-label="小缘婚礼助手">
        <header class="panel-head">
          <div class="who">
            <span class="avatar">缘</span>
            <div>
              <strong>小缘</strong>
              <small>婚礼策划助手 · 资料来自平台</small>
            </div>
          </div>
          <div class="head-actions">
            <button class="link" :class="{ on: planMode }" title="婚礼方案（逐步收集信息）" @click="startPlan">方案</button>
            <button class="link" :class="{ on: traceEnabled }" title="设置（轨迹 / 个性化）" @click="settingsOpen = !settingsOpen">⚙</button>
            <button v-if="messages.length && view === 'chat'" class="link plus" title="开始新对话" @click="reset">＋</button>
            <button class="icon" title="收起" @click="open = false">×</button>
          </div>
        </header>

        <!-- 「历史」「我的方案」做成两个小按钮放在头部下方：380px 宽的面板塞不进更多头部入口 -->
        <nav v-if="loggedIn" class="panel-nav" aria-label="小缘面板导航">
          <button :class="{ on: view === 'history' }" title="我的历史对话" @click="toggleHistory">历史</button>
          <button :class="{ on: view === 'plans' }" title="我生成的婚礼方案" @click="togglePlans">我的方案</button>
        </nav>

        <div v-if="settingsOpen" class="settings">
          <label><input type="checkbox" v-model="traceEnabled" /> 显示调用轨迹</label>
          <label><input type="checkbox" v-model="personalize" /> 使用我的画像</label>
          <button class="link" :disabled="!lastTrace" @click="copyTrace">复制轨迹 JSON</button>
        </div>

        <div ref="bodyRef" class="panel-body">
          <!-- 游客 -->
          <div v-if="!loggedIn" class="guest">
            <p>我是小缘。登录后可以问我：平台规则、怎么选服务、婚礼怎么安排。</p>
            <button class="primary" @click="goLogin">去登录</button>
            <p class="hint">登录后还能让我按预算和城市帮你挑服务。</p>
          </div>

          <!-- 历史对话列表 -->
          <template v-else-if="view === 'history'">
            <div class="history-head">
              <span>我的历史对话</span>
              <button class="link" @click="view = 'chat'">返回</button>
            </div>
            <p v-if="!history.length" class="empty">还没有历史对话，问一句就有了。</p>
            <button v-for="c in history" :key="c.id" class="history-item" @click="openConversation(c.id)">
              <span class="hi-title">{{ c.title || '未命名会话' }}</span>
              <span class="hi-meta">{{ c.messageCount }} 条 · {{ fmtTime(c.updatedAt) }}</span>
              <span v-if="c.lastMessage" class="hi-last">{{ c.lastMessage }}</span>
            </button>
          </template>

          <!-- 我的方案列表：方案对话不进普通历史，靠这里找回 -->
          <template v-else-if="view === 'plans'">
            <div class="history-head">
              <span>我的方案</span>
              <button class="link" @click="view = 'chat'">返回</button>
            </div>
            <p v-if="plansLoading" class="empty">方案加载中…</p>
            <p v-else-if="!plans.length" class="empty">还没有方案，点上方「方案」聊聊你的婚礼想法。</p>
            <button v-for="p in plans" :key="p.id" class="history-item" @click="openPlan(p.id)">
              <span class="hi-title">{{ p.title || '未命名方案' }}</span>
              <span class="hi-meta">
                <span class="plan-tag" :class="'ps-' + p.status">{{ planStatusLabel(p.status) }}</span>
                · v{{ p.version ?? 1 }} · 更新于 {{ fmtTime(p.updatedAt) }}
              </span>
            </button>
          </template>

          <!-- 对话 -->
          <template v-else>
            <div v-if="!messages.length" class="welcome">
              <p>你好，我是小缘。今天想先解决哪件事？</p>
              <div class="chips">
                <button v-for="q in quickQuestions" :key="q" @click="ask(q)">{{ q }}</button>
              </div>
            </div>

            <div v-for="(m, i) in messages" :key="i" :class="['msg', m.role]">
              <div class="bubble" v-html="render(m.content)"></div>
              <button v-if="m.hasTrace" class="trace-link" @click="openTrace(m.id)">查看当时的轨迹</button>
              <div v-if="m.citations && m.citations.length" class="cites">
                <button v-for="c in m.citations" :key="c.chunkId" class="cite"
                        :class="{ clickable: c.sourceType === 'SERVICE' }"
                        :title="c.snippet"
                        @click="openCitation(c)">
                  <span class="i">[{{ c.index }}]</span>
                  <span class="t">{{ typeLabel(c.sourceType) }}·{{ c.title || '资料' }}</span>
                </button>
              </div>
            </div>

            <div v-if="loading" class="msg assistant">
              <div class="bubble typing"><i></i><i></i><i></i></div>
            </div>

            <!-- 调试面板：这次回答到底做了什么（检索命中、耗时、注入的画像） -->
            <details v-if="traceEnabled && lastTrace" class="trace" open>
              <summary>本次调用轨迹 · {{ traceTotal }} ms</summary>
              <div class="trace-row" v-for="s in lastTrace.steps" :key="s.name">
                <span class="tr-name">{{ s.name }}</span>
                <span class="tr-ms">{{ s.ms }}ms</span>
                <span class="tr-detail">{{ s.detail }}</span>
              </div>
              <div class="trace-sub">检索命中（分数越高越相关）</div>
              <div class="trace-hit" :class="{ unused: !c.used }" v-for="c in lastTrace.chunks" :key="c.chunkId">
                <span class="th-idx">{{ c.used ? '[' + c.index + ']' : '候选' }}</span>
                <span class="th-type">{{ c.sourceType }}#{{ c.sourceId }}</span>
                <span class="th-score">{{ c.score }}</span>
                <span class="th-title">{{ c.title }}</span>
              </div>
              <template v-if="lastTrace.memory && lastTrace.memory.length">
                <template v-if="lastTrace.tools && lastTrace.tools.length">
                <div class="trace-sub">工具调用</div>
                <div class="tool-row" v-for="(t, i) in lastTrace.tools" :key="i">
                  <span class="tool-name">{{ t.name }}</span>
                  <span class="tool-args">{{ t.args }}</span>
                  <span class="tool-ms">{{ t.ms }}ms</span>
                </div>
              </template>
              <div class="trace-sub">注入的跨会话记忆</div>
                <p class="trace-profile" v-for="(m, i) in lastTrace.memory" :key="i">{{ m }}</p>
              </template>
              <div class="trace-sub">注入的用户画像</div>
              <p class="trace-profile">{{ lastTrace.userProfile }}</p>
              <div class="trace-foot">
                prompt {{ lastTrace.promptChars }} 字 · 模型 {{ lastTrace.model }}
                <span v-if="lastTrace.totalTokens"> · token {{ lastTrace.promptTokens }} + {{ lastTrace.completionTokens }} = {{ lastTrace.totalTokens }}</span>
              </div>
              <details class="trace-prompt" v-if="lastTrace.prompt">
                <summary>查看拼好的 prompt</summary>
                <pre>{{ lastTrace.prompt }}</pre>
              </details>
            </details>
          </template>
        </div>

        <!-- 方案模式条：显示已收集的槽位（空的先不占位置）与退出入口 -->
        <div v-if="loggedIn && planMode && view === 'chat'" class="plan-bar">
          <span class="pb-title">方案模式</span>
          <div v-if="planChips.length" class="pb-slots">
            <span v-for="c in planChips" :key="c.key" class="slot on">{{ c.label }}：{{ c.value }}</span>
          </div>
          <button class="pb-exit" title="退出方案模式，回到普通问答" @click="exitPlan">退出方案</button>
        </div>

        <footer v-if="loggedIn" class="panel-foot">
          <textarea v-model="input" rows="1" placeholder="例如：3 万预算、20 桌、户外，帮我看看"
                    @keydown.enter.exact.prevent="send" @input="autoGrow"></textarea>
          <button class="send" :disabled="loading || !input.trim()" @click="send">发送</button>
        </footer>
      </section>
    </transition>

    <button v-if="!open" class="launcher" title="和小缘聊聊" @click="open = true">
      <span class="dot"></span>
      <span class="launcher-text">小缘</span>
    </button>
  </div>
</template>

<script setup>
import { nextTick, ref, computed, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { getToken, getRole, getUserId } from '@/store/auth'
import { agentChat, agentPlanChat, getConversation, getMessageTrace, listConversations, myPlans, getPlan } from '@/api/agent'

const route = useRoute()
const router = useRouter()

const open = ref(false)
const input = ref('')
const loading = ref(false)
const messages = ref([])
const bodyRef = ref(null)
// 面板当前视图：对话 / 历史对话 / 我的方案（互斥，避免两个列表同时展开）
const view = ref('chat')
const history = ref([])
const plans = ref([])
const plansLoading = ref(false)
const traceEnabled = ref(false)
const settingsOpen = ref(false)
const personalize = ref(localStorage.getItem('agent_personalize') !== '0')
const planMode = ref(false)
const planSlots = ref({})
const planRestart = ref(false)
const lastTrace = ref(null)
const traceTotal = computed(() => (lastTrace.value?.steps || []).reduce((a, s) => a + (s.ms || 0), 0))
// 会话 id 统一由下面的 restoreDock() 恢复（agent_dock_v1 优先，兼容旧键 agent_conv）
const conversationId = ref(null)

const loggedIn = computed(() => !!getToken())
// 登录页不显示；管理端「小缘监控」是监督页面，浮窗会挡表格，也不显示
const hidden = computed(() => route.path.startsWith('/login') || route.path === '/admin/agent')
const role = computed(() => getRole())
// 登录用户 id：退出/换号时据此丢弃上一位用户的面板缓存，避免串号
const uid = computed(() => getUserId() || '')

const quickQuestions = [
  '怎么成为商家？',
  '退款是怎么处理的？',
  '评价为什么会被隐藏？',
  '帮我找 3 万以内的户外场地'
]

const typeLabel = (t) => ({ SERVICE: '服务', EVALUATION: '评价', KB: '规则', ARTICLE: '资讯' }[t] || '资料')

const PLAN_STATUS_LABEL = { DRAFT: '草稿', CONFIRMED: '已确认', ABANDONED: '已放弃' }
const planStatusLabel = (s) => PLAN_STATUS_LABEL[s] || s || '未知'

const PLAN_SLOT_META = [
  { key: 'city', label: '城市' },
  { key: 'weddingDate', label: '婚期' },
  { key: 'budget', label: '预算' },
  { key: 'guestCount', label: '人数' },
  { key: 'style', label: '风格' }
]

// 方案模式条上展示的已收集槽位：空值不占位置；预算加千分位、人数带单位
const planChips = computed(() => {
  const s = planSlots.value || {}
  const chips = []
  for (const { key, label } of PLAN_SLOT_META) {
    const raw = s[key]
    if (raw === null || raw === undefined || String(raw).trim() === '') continue
    let value = String(raw)
    if (key === 'budget') {
      const n = Number(raw)
      value = '¥' + (Number.isFinite(n) ? n.toLocaleString('zh-CN') : String(raw))
    } else if (key === 'guestCount') {
      value = value + ' 人'
    }
    chips.push({ key, label, value })
  }
  return chips
})

// 极简渲染：先转义，再把 **粗体** 与换行变成 HTML（不引入 markdown 库）
function render(text) {
  const esc = (text || '')
    .replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;')
  return esc
    .replace(/\*\*(.+?)\*\*/g, '<strong>$1</strong>')
    .replace(/\n/g, '<br>')
}

function autoGrow(e) {
  const el = e.target
  el.style.height = 'auto'
  el.style.height = Math.min(96, el.scrollHeight) + 'px'
}

function scrollBottom() {
  nextTick(() => {
    if (bodyRef.value) bodyRef.value.scrollTop = bodyRef.value.scrollHeight
  })
}

// —— 面板状态持久化（R-21 / R-32）——
// 方案对话不写普通会话历史，刷新后靠 sessionStorage 把消息、会话 id、方案模式/槽位一起恢复，
// 避免"界面清空但隐藏的 conversationId 还在续聊旧会话"。
const DOCK_KEY = 'agent_dock_v1'
const LEGACY_CONV_KEY = 'agent_conv'

function dockSnapshot() {
  return {
    uid: getUserId() || '',
    // 只存消息摘要与引用，不存 trace 原文（体积大且只用于当轮调试）
    messages: messages.value.map(m => ({
      id: m.id,
      role: m.role,
      content: m.content,
      citations: m.citations || [],
      hasTrace: !!m.hasTrace
    })),
    conversationId: conversationId.value,
    planMode: planMode.value,
    planSlots: planSlots.value || {},
    planRestart: planRestart.value
  }
}

function restoreDock() {
  loading.value = false
  if (!loggedIn.value) {
    // 游客/登录失效：不恢复，也清掉可能残留的旧用户缓存
    sessionStorage.removeItem(DOCK_KEY)
    sessionStorage.removeItem(LEGACY_CONV_KEY)
    return
  }
  let saved = null
  try {
    saved = JSON.parse(sessionStorage.getItem(DOCK_KEY) || 'null')
  } catch (e) {
    saved = null
  }
  // 只恢复当前登录用户自己的缓存；uid 对不上（退出后换号/旧数据）直接忽略
  if (saved && typeof saved === 'object' && !Array.isArray(saved) &&
      String(saved.uid || '') === String(getUserId() || '')) {
    const msgs = Array.isArray(saved.messages) ? saved.messages : []
    // 逐条校验再恢复：结构不对/旧版本的脏数据直接丢弃，避免模板渲染出错
    messages.value = msgs
      .filter(m => m && (m.role === 'user' || m.role === 'assistant') && typeof m.content === 'string')
      .map(m => ({
        id: m.id,
        role: m.role,
        content: m.content,
        citations: Array.isArray(m.citations) ? m.citations : [],
        hasTrace: !!m.hasTrace
      }))
    const cid = Number(saved.conversationId)
    conversationId.value = Number.isFinite(cid) && cid > 0 ? cid : null
    planMode.value = !!saved.planMode
    planSlots.value = saved.planSlots && typeof saved.planSlots === 'object' && !Array.isArray(saved.planSlots)
      ? saved.planSlots
      : {}
    // restart 只在方案模式下有意义：恢复时保留用户点「方案」时的重启选择
    planRestart.value = planMode.value && !!saved.planRestart
    return
  }
  if (saved) {
    // 缓存损坏或属于其他用户：丢弃，不再回退旧键，避免把上一位用户的会话接上
    sessionStorage.removeItem(DOCK_KEY)
    sessionStorage.removeItem(LEGACY_CONV_KEY)
    return
  }
  // 兼容旧键：没有完整面板状态时，至少沿用老的会话 id（旧版本只存了这个）
  const legacy = Number(sessionStorage.getItem(LEGACY_CONV_KEY) || 0)
  conversationId.value = Number.isFinite(legacy) && legacy > 0 ? legacy : null
}

function persistDock() {
  // 未登录、或正在等回复时不写：避免把"半轮"对话落盘，刷新后出现没人应答的用户气泡
  if (!loggedIn.value || loading.value) return
  if (!messages.value.length && !conversationId.value && !planMode.value) {
    // 没有可恢复的内容（新对话/已清空）：删键，而不是写一份空壳
    sessionStorage.removeItem(DOCK_KEY)
    sessionStorage.removeItem(LEGACY_CONV_KEY)
    return
  }
  try {
    sessionStorage.setItem(DOCK_KEY, JSON.stringify(dockSnapshot()))
    if (conversationId.value) sessionStorage.setItem(LEGACY_CONV_KEY, String(conversationId.value))
    else sessionStorage.removeItem(LEGACY_CONV_KEY)
  } catch (e) {
    // 存储被禁用/写满时静默降级：只影响刷新恢复，不影响当前对话
  }
}

restoreDock()

// 退出 / 换号 / 重新登录：面板里是上一位用户的消息，必须丢弃，避免串号
watch(uid, (next, prev) => {
  if (next === prev) return
  messages.value = []
  conversationId.value = null
  planMode.value = false
  planRestart.value = false
  planSlots.value = {}
  input.value = ''
  lastTrace.value = null
  history.value = []
  plans.value = []
  view.value = 'chat'
  sessionStorage.removeItem(DOCK_KEY)
  sessionStorage.removeItem(LEGACY_CONV_KEY)
})

// 消息 / 会话 id / 方案模式任何变化都落盘；loading 也放进依赖，
// 保证一轮请求结束（loading 从 true 回到 false）时把最终状态写进去
watch([messages, conversationId, planMode, planSlots, planRestart, loading], persistDock, { deep: true })
// 打开面板时滚到最新一条（刷新恢复后也能直接看到最后的消息）
watch(open, (v) => { if (v) scrollBottom() })

// —— 错误处理（R-33）——
// http.js 的兼容分支：HTTP 200 + 业务 code != 200 时也会抛 Error（无 response，但带 __notified 与中文 msg）
function isWrappedBizError(e) {
  return !e?.response && !!e?.__notified && !!e?.message &&
    e?.code !== 'ERR_NETWORK' && e?.code !== 'ECONNABORTED' && e?.code !== 'ETIMEDOUT'
}

// 服务端明确拒绝（400 业务校验 / 401 未登录 / 403 无权限）时，这句话并没有被接收
function rejectedByServer(e) {
  const status = e?.response?.status
  return status === 400 || status === 401 || status === 403 || isWrappedBizError(e)
}

// 有响应就展示服务端文案；只有无响应（网络故障/超时）才用兜底句
function errorMessageOf(e, networkFallback) {
  if (e?.response) return e.response.data?.msg || e?.message || networkFallback
  return isWrappedBizError(e) ? e.message : networkFallback
}

// 撤销刚推入的用户气泡并把原文填回输入框（先确认最后一条确实是本次用户消息）
function rollbackUserMessage(text) {
  const last = messages.value[messages.value.length - 1]
  if (last && last.role === 'user' && last.content === text) {
    messages.value.pop()
    input.value = text
  }
}

// —— 方案模式 ——
// 进入方案模式：先给一句开场，再让用户随便说
function beginPlan(restart) {
  planMode.value = true
  planRestart.value = restart
  planSlots.value = {}
  view.value = 'chat'
  messages.value.push({ role: 'assistant', content: '好，我们一步步来。先说说你想在哪座城市办、大概什么时候？预算和人数也可以一起说。' })
  scrollBottom()
}

// 槽位缺项翻成中文（与后端 AgentPlanSlots.missing() 同口径：风格缺省也算待补）
function missingLabels(slots) {
  const s = slots || {}
  const blank = (v) => v === null || v === undefined || String(v).trim() === ''
  const miss = []
  if (blank(s.city)) miss.push('城市')
  if (blank(s.weddingDate)) miss.push('婚期')
  if (blank(s.budget)) miss.push('预算')
  if (blank(s.guestCount)) miss.push('人数')
  if (blank(s.style)) miss.push('风格')
  return miss
}

// 续上一份还没出方案的草稿：不重开、不放弃
function continueDraft(draft) {
  const slots = draft?.slots || {}
  planMode.value = true
  planRestart.value = false
  planSlots.value = slots
  view.value = 'chat'
  const miss = missingLabels(slots)
  messages.value.push({
    role: 'assistant',
    content: miss.length
      ? `继续上次的方案，还差：${miss.join('、')}。直接告诉我就行。`
      : '继续上次的方案，信息已经齐了，直接说「重新出方案」就能再生成一版。'
  })
  scrollBottom()
}

// 防连点：确认框/查询期间再点「方案」直接忽略
let planBusy = false

async function ask(q) {
  input.value = q
  await send()
}

async function send() {
  const text = input.value.trim()
  if (!text || loading.value) return
  if (!loggedIn.value) {
    ElMessage.warning('登录后才能和小缘对话')
    return
  }
  // 在历史/我的方案视图里直接发消息时切回对话视图，避免回复落在看不见的消息区
  view.value = 'chat'
  if (planMode.value) {
    await sendPlan(text)
    return
  }
  messages.value.push({ role: 'user', content: text })
  input.value = ''
  loading.value = true
  scrollBottom()
  try {
    localStorage.setItem('agent_personalize', personalize.value ? '1' : '0')
    const data = await agentChat({
      message: text,
      conversationId: conversationId.value,
      debug: traceEnabled.value,
      personalize: personalize.value
    })
    lastTrace.value = data.trace || null
    if (data.plan) {
      // 后端命中方案意图：done=true 表示这一轮已直接出方案，此时不进方案模式，
      // 后续普通提问必须走 /api/agent/chat（否则会一直重复返回旧方案，R-20）
      planMode.value = !(data.plan && data.plan.done)
      planRestart.value = false
      planSlots.value = data.plan.slots || {}
      if (data.conversationId) {
        // 方案分支若创建/返回了会话就接上，方便后续继续聊；没返回则沿用原会话 id
        conversationId.value = data.conversationId
        sessionStorage.setItem(LEGACY_CONV_KEY, String(conversationId.value))
      }
      // /chat 的 answer 已包含 notice 文案（后端拼好），直接展示
      messages.value.push({ role: 'assistant', content: data.answer })
      return
    }
    if (data.conversationId) {
      conversationId.value = data.conversationId
      sessionStorage.setItem(LEGACY_CONV_KEY, String(conversationId.value))
    }
    messages.value.push({ role: 'assistant', content: data.answer, citations: data.citations || [] })
  } catch (e) {
    // http.js 已经在拦截器里弹过 toast，这里只处理面板气泡，不要重复提示。
    // 400/401/403 说明这句话没被服务端接收：撤掉用户气泡、把原文填回输入框；
    // 只有网络故障/超时才显示"没连上"兜底。
    const msg = errorMessageOf(e, '刚才没连上，稍后再试一次。')
    if (rejectedByServer(e)) rollbackUserMessage(text)
    messages.value.push({ role: 'assistant', content: msg, citations: [] })
  } finally {
    loading.value = false
    scrollBottom()
  }
}

function openCitation(c) {
  if (c.sourceType !== 'SERVICE') return
  router.push(`/services/${c.sourceId}`)
  open.value = false
}

// 点「方案」先查服务端草稿（R-21）：
// - 有已生成过方案的草稿：必须二次确认，取消则什么都不动；
// - 有还没出方案的草稿：接着上次的槽位继续，不重开也不放弃；
// - 没有草稿：正常新开。
async function startPlan() {
  if (!loggedIn.value) {
    ElMessage.warning('登录后才能规划婚礼方案')
    return
  }
  if (planBusy || loading.value) return
  planBusy = true
  try {
    let list
    try {
      list = await myPlans()
    } catch (e) {
      if (!loggedIn.value) return // 查询期间登录态已失效：交给登录态监听清理，不再开方案
      // 查草稿失败：降级为新开方案，但明确不带 restart ——
      // 宁可让用户沿用服务端已有草稿，也不能因为一次查询失败就误把已有方案放弃
      beginPlan(false)
      return
    }
    if (!loggedIn.value) return // 查询期间退出/换号：不把上一位用户带进方案模式
    // myPlans 按更新时间倒序，第一条 DRAFT 就是当前最新草稿
    const draft = (Array.isArray(list) ? list : []).find(p => p && p.status === 'DRAFT')
    const hasItems = Array.isArray(draft?.items) && draft.items.length > 0
    if (draft && hasItems) {
      try {
        await ElMessageBox.confirm(
          '你有一份已生成的方案草稿，重新开始会放弃它；继续吗？',
          '重新开始方案',
          { confirmButtonText: '放弃并重开', cancelButtonText: '先不重开', type: 'warning' }
        )
      } catch (e) {
        // 用户取消（先不重开）：保持现状，不进入方案模式；同时解除可能已挂起的 restart，
        // 避免之前确认过"放弃并重开"后取消，再发消息时仍把旧草稿弃掉
        planRestart.value = false
        return
      }
      beginPlan(true)
      return
    }
    if (draft) {
      // 还没出过方案的草稿：直接续上
      continueDraft(draft)
      return
    }
    beginPlan(true)
  } finally {
    planBusy = false
  }
}

function exitPlan() {
  planMode.value = false
  planRestart.value = false
  messages.value.push({ role: 'assistant', content: '已退出方案模式，还有需要随时问我。' })
  scrollBottom()
}

// 方案对话：每轮要么追问，要么直接给方案
async function sendPlan(text) {
  messages.value.push({ role: 'user', content: text })
  input.value = ''
  loading.value = true
  scrollBottom()
  try {
    const data = await agentPlanChat({ message: text, restart: planRestart.value })
    // 本轮请求成功，restart 已被后端消费；之后每轮都是正常续聊
    planRestart.value = false
    planSlots.value = data.slots || {}
    // 修正说明（日期无效/顺延、预算未采纳、人数不合法等）拼在追问或方案正文前面
    const notice = data.notice ? String(data.notice).trim() : ''
    if (data.done && data.plan) {
      // 方案已生成：退出方案模式，后续普通提问走 /api/agent/chat（R-20）
      planMode.value = false
      planRestart.value = false
      const planText = data.plan.text || '方案生成好了。'
      messages.value.push({ role: 'assistant', content: notice ? `${notice}\n\n${planText}` : planText })
    } else {
      const question = data.question || '再补充一点信息？'
      messages.value.push({ role: 'assistant', content: notice ? `${notice}\n\n${question}` : question })
    }
  } catch (e) {
    // 与 send() 同口径：400/401/403 撤销用户气泡并回填输入；网络故障才用"没算出来"兜底
    const msg = errorMessageOf(e, '方案这轮没算出来，稍后再试一次。')
    if (rejectedByServer(e)) rollbackUserMessage(text)
    // 网络故障/超时无法确定服务端是否已消费 restart：重试时改为续聊，
    // 避免把超时前可能已经生成好的草稿又当成旧草稿弃掉
    if (!e?.response && !isWrappedBizError(e)) planRestart.value = false
    messages.value.push({ role: 'assistant', content: msg })
  } finally {
    loading.value = false
    scrollBottom()
  }
}

// 复制本次轨迹，便于贴到剪贴板里对比
async function copyTrace() {
  if (!lastTrace.value) return
  const text = JSON.stringify(lastTrace.value, null, 2)
  try {
    await navigator.clipboard.writeText(text)
    ElMessage.success('轨迹 JSON 已复制')
  } catch (e) {
    ElMessage.warning('复制失败，可展开 prompt 手动复制')
  }
}

function reset() {
  messages.value = []
  conversationId.value = null
  lastTrace.value = null
  planMode.value = false
  planRestart.value = false
  planSlots.value = {}
  input.value = ''
  view.value = 'chat'
  // 新对话清空持久化键；persistDock 在状态变空时也会删键，双保险
  sessionStorage.removeItem(DOCK_KEY)
  sessionStorage.removeItem(LEGACY_CONV_KEY)
}

// 历史对话列表
async function toggleHistory() {
  if (view.value === 'history') {
    view.value = 'chat'
    return
  }
  view.value = 'history'
  try {
    history.value = await listConversations()
  } catch (e) {
    history.value = []
    if (!e?.__notified) ElMessage.error('历史对话加载失败')
  }
}

// 我的方案列表：每次打开都重新拉，保证刚生成的草稿/方案能立刻看到
async function togglePlans() {
  if (view.value === 'plans') {
    view.value = 'chat'
    return
  }
  view.value = 'plans'
  plansLoading.value = true
  try {
    plans.value = (await myPlans()) || []
  } catch (e) {
    plans.value = []
    if (!e?.__notified) ElMessage.error('我的方案加载失败')
  } finally {
    plansLoading.value = false
  }
}

// 打开一份方案：没出方案的 DRAFT 继续补充；已出方案/历史方案直接把正文展示出来
async function openPlan(id) {
  try {
    const d = await getPlan(id)
    if (!d) throw new Error('方案不存在或不属于你')
    const slots = d.slots || {}
    const items = Array.isArray(d.items) ? d.items : []
    lastTrace.value = null
    if (d.status === 'DRAFT' && !items.length) {
      // 草稿还没出方案：切回方案模式继续收集，不重开
      continueDraft({ slots, title: d.title })
      return
    }
    // 已生成的方案或历史方案：正文当助手消息展示，同时退出方案模式
    planMode.value = false
    planRestart.value = false
    planSlots.value = slots
    view.value = 'chat'
    messages.value.push({
      role: 'assistant',
      content: d.text || `【${d.title || '我的方案'}】\n（这份方案暂时没有正文）`
    })
    scrollBottom()
  } catch (e) {
    // 打开失败：拦截器已弹过服务端文案时不重复弹
    if (!e?.__notified) ElMessage.error(e?.message || '方案打开失败')
  }
}

// 打开一条历史：把消息灌回面板，会话 id 接着用
async function openConversation(id) {
  try {
    const d = await getConversation(id)
    messages.value = (d.messages || []).map(m => ({ id: m.id, role: m.role, content: m.content, citations: m.citations || [], hasTrace: m.hasTrace }))
    conversationId.value = d.id
    sessionStorage.setItem(LEGACY_CONV_KEY, String(d.id))
    // 打开普通历史会话即离开方案模式，否则后续提问还会被送进方案对话
    planMode.value = false
    planRestart.value = false
    planSlots.value = {}
    lastTrace.value = null
    view.value = 'chat'
    scrollBottom()
  } catch (e) {
    if (!e?.__notified) ElMessage.error('这条对话打不开了')
  }
}

// 回看某条历史回答的轨迹（后端只允许本人）
async function openTrace(messageId) {
  try {
    lastTrace.value = await getMessageTrace(messageId)
    traceEnabled.value = true
  } catch (e) {
    ElMessage.warning('这条回答没有留轨迹')
  }
}

// 时间显示：今天只显示时分，早于今天就显示月日
function fmtTime(t) {
  if (!t) return ''
  const d = new Date(t)
  if (Number.isNaN(d.getTime())) return ''
  const now = new Date()
  const sameDay = d.toDateString() === now.toDateString()
  const hh = String(d.getHours()).padStart(2, '0')
  const mm = String(d.getMinutes()).padStart(2, '0')
  return sameDay ? `${hh}:${mm}` : `${d.getMonth() + 1}-${d.getDate()} ${hh}:${mm}`
}

function goLogin() {
  open.value = false
  router.push('/login')
}
</script>

<style scoped>
.agent-dock { position: fixed; right: 24px; bottom: 88px; z-index: 120; }

/* —— 唤起按钮 —— */
.launcher {
  display: flex; align-items: center; gap: 8px;
  padding: 10px 16px 10px 12px;
  border: 1px solid var(--border); border-radius: var(--radius-pill);
  background: var(--surface); color: var(--ink);
  box-shadow: 0 8px 24px rgba(46, 32, 36, .14);
  cursor: pointer; font-size: var(--fs-sm); letter-spacing: .02em;
  transition: transform .16s ease, box-shadow .16s ease;
}
.launcher:hover { transform: translateY(-2px); box-shadow: 0 12px 28px rgba(46, 32, 36, .18); }
.launcher .dot {
  width: 10px; height: 10px; border-radius: 50%;
  background: var(--rose-500); box-shadow: 0 0 0 4px var(--rose-100);
}
.launcher-text { font-weight: 600; }

/* —— 面板 —— */
.panel {
  width: 380px; height: 560px; display: flex; flex-direction: column;
  background: var(--surface); border: 1px solid var(--border);
  border-radius: var(--radius-lg); overflow: hidden;
  box-shadow: 0 24px 60px rgba(46, 32, 36, .22);
}
.panel-head {
  display: flex; align-items: center; justify-content: space-between;
  padding: 14px 16px; border-bottom: 1px solid var(--border); background: var(--bg);
}
.who { display: flex; align-items: center; gap: 10px; }
.avatar {
  width: 34px; height: 34px; border-radius: 50%;
  display: grid; place-items: center;
  background: linear-gradient(135deg, var(--rose-300), var(--rose-500));
  color: #fff; font-size: var(--fs-sm); font-weight: 700;
}
.who strong { display: block; font-size: var(--fs-sm); color: var(--ink); }
.who small { display: block; font-size: var(--fs-xs); color: var(--ink-faint); white-space: nowrap; }
.head-actions { display: flex; align-items: center; gap: 6px; flex-shrink: 0; }
.head-actions .link { white-space: nowrap; }
.head-actions .plus { font-size: 15px; line-height: 1; }
.head-actions .link {
  border: 0; background: none; color: var(--ink-soft); font-size: var(--fs-xs); cursor: pointer;
}
.head-actions .icon {
  width: 28px; height: 28px; border: 0; border-radius: 50%;
  background: var(--bg-deep); color: var(--ink-soft); font-size: 18px; line-height: 1; cursor: pointer;
}

/* —— 次级导航：历史 / 我的方案 —— */
.panel-nav {
  display: flex; align-items: center; gap: 6px;
  padding: 8px 14px; border-bottom: 1px solid var(--border); background: var(--surface);
}
.panel-nav button {
  padding: 3px 10px; border: 1px solid var(--border); border-radius: var(--radius-pill);
  background: var(--bg); color: var(--ink-soft); font-size: var(--fs-xs); cursor: pointer;
}
.panel-nav button:hover { border-color: var(--rose-200); color: var(--rose-600); }
.panel-nav button.on { color: var(--rose-600); border-color: var(--rose-200); background: var(--rose-50); font-weight: 600; }

/* —— 消息区 —— */
.panel-body { flex: 1; overflow-y: auto; padding: 16px; background: var(--bg); scroll-behavior: smooth; }
.welcome p { margin: 0 0 12px; font-size: var(--fs-sm); color: var(--ink-soft); }
.chips { display: flex; flex-wrap: wrap; gap: 8px; }
.chips button {
  padding: 7px 12px; border: 1px solid var(--rose-200); border-radius: var(--radius-pill);
  background: var(--rose-50); color: var(--rose-600);
  font-size: var(--fs-xs); cursor: pointer;
}
.chips button:hover { background: var(--rose-100); }

.msg { display: flex; flex-direction: column; margin-bottom: 14px; }
.msg.user { align-items: flex-end; }
.bubble {
  max-width: 88%; padding: 10px 12px; border-radius: var(--radius);
  font-size: var(--fs-sm); line-height: var(--lh-body); white-space: normal; word-break: break-word;
}
.msg.user .bubble { background: var(--rose-500); color: #fff; border-bottom-right-radius: 4px; }
.msg.assistant .bubble { background: var(--surface); color: var(--ink); border: 1px solid var(--border); border-bottom-left-radius: 4px; }

.cites { display: flex; flex-wrap: wrap; gap: 6px; margin-top: 8px; }
.cite {
  display: inline-flex; align-items: center; gap: 6px; max-width: 100%;
  padding: 4px 8px; border: 1px solid var(--border); border-radius: var(--radius-sm);
  background: var(--surface); color: var(--ink-soft); font-size: var(--fs-xs);
}
.cite .i { color: var(--rose-600); font-weight: 600; }
.cite .t { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.cite.clickable { cursor: pointer; border-color: var(--rose-200); }
.cite.clickable:hover { background: var(--rose-50); }

.typing { display: flex; gap: 4px; padding: 12px 14px; }
.typing i {
  width: 6px; height: 6px; border-radius: 50%; background: var(--ink-faint);
  animation: blink 1.2s infinite ease-in-out;
}
.typing i:nth-child(2) { animation-delay: .2s; }
.typing i:nth-child(3) { animation-delay: .4s; }
@keyframes blink { 0%, 80%, 100% { opacity: .25 } 40% { opacity: 1 } }

/* —— 游客 —— */
.guest { padding: 24px 8px; text-align: center; }
.guest p { font-size: var(--fs-sm); color: var(--ink-soft); line-height: var(--lh-body); }
.guest .primary {
  margin: 12px 0; padding: 10px 22px; border: 0; border-radius: var(--radius-pill);
  background: var(--rose-500); color: #fff; font-size: var(--fs-sm); cursor: pointer;
}
.guest .hint { font-size: var(--fs-xs); color: var(--ink-faint); }

/* —— 输入 —— */
.panel-foot {
  display: flex; gap: 8px; align-items: flex-end;
  padding: 12px; border-top: 1px solid var(--border); background: var(--surface);
}
.panel-foot textarea {
  flex: 1; resize: none; max-height: 96px; padding: 9px 10px;
  border: 1px solid var(--border); border-radius: var(--radius-sm);
  font-size: var(--fs-sm); color: var(--ink); font-family: inherit; line-height: 1.5;
  outline: none;
}
.panel-foot textarea:focus { border-color: var(--rose-300); }
.send {
  padding: 9px 16px; border: 0; border-radius: var(--radius-sm);
  background: var(--rose-500); color: #fff; font-size: var(--fs-sm); cursor: pointer;
}
.send:disabled { opacity: .5; cursor: not-allowed; }

/* —— 进出场 —— */
.agent-panel-enter-active, .agent-panel-leave-active { transition: opacity .18s ease, transform .18s ease; }
.agent-panel-enter-from, .agent-panel-leave-to { opacity: 0; transform: translateY(8px) scale(.98); }

@media (max-width: 480px) {
  .panel { width: calc(100vw - 24px); height: 70vh; }
  .agent-dock { right: 12px; bottom: 76px; }
}

/* 历史列表 */
.history-head { display: flex; justify-content: space-between; align-items: center; margin-bottom: 10px; font-size: var(--fs-sm); color: var(--ink-soft); }
.history-head .link { border: 0; background: none; color: var(--rose-600); font-size: var(--fs-xs); cursor: pointer; }
.history-item {
  display: flex; flex-direction: column; gap: 2px; width: 100%; text-align: left;
  padding: 10px 12px; margin-bottom: 8px; border: 1px solid var(--border); border-radius: var(--radius-sm);
  background: var(--surface); cursor: pointer;
}
.history-item:hover { border-color: var(--rose-200); background: var(--rose-50); }
.hi-title { font-size: var(--fs-sm); color: var(--ink); font-weight: 600; }
.hi-meta { font-size: var(--fs-xs); color: var(--ink-faint); }
.hi-last { font-size: var(--fs-xs); color: var(--ink-soft); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.empty { font-size: var(--fs-sm); color: var(--ink-faint); text-align: center; padding: 24px 0; }

/* 方案状态标签：草稿走主色，已确认用成功色，已放弃置灰 */
.plan-tag {
  display: inline-block; padding: 0 6px; border-radius: var(--radius-pill);
  border: 1px solid var(--border); font-size: 11px; line-height: 1.6;
}
.plan-tag.ps-DRAFT { color: var(--rose-600); background: var(--rose-50); border-color: var(--rose-200); }
.plan-tag.ps-CONFIRMED { color: var(--success); background: rgba(47, 125, 91, .08); border-color: rgba(47, 125, 91, .3); }
.plan-tag.ps-ABANDONED { color: var(--ink-faint); background: var(--bg); border-color: var(--border); }

/* 调试轨迹 */
.trace { margin-top: 10px; border: 1px dashed var(--border); border-radius: var(--radius-sm); padding: 8px 10px; background: var(--surface); }
.trace summary { cursor: pointer; font-size: var(--fs-xs); color: var(--ink-soft); }
.trace-row { display: grid; grid-template-columns: 64px 44px 1fr; gap: 6px; font-size: var(--fs-xs); padding: 3px 0; border-bottom: 1px dotted var(--border); }
.tr-name { color: var(--ink); font-weight: 600; }
.tr-ms { color: var(--rose-600); text-align: right; }
.tr-detail { color: var(--ink-soft); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.trace-sub { margin: 8px 0 4px; font-size: var(--fs-xs); color: var(--ink-faint); }
.trace-hit { display: grid; grid-template-columns: 26px 1fr 34px; gap: 6px; font-size: var(--fs-xs); color: var(--ink-soft); padding: 2px 0; }
.th-idx { color: var(--rose-600); }
.th-type { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.th-score { text-align: right; color: var(--ink); }
.th-title { grid-column: 2 / 4; color: var(--ink-faint); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.trace-profile { font-size: var(--fs-xs); color: var(--ink-soft); line-height: 1.5; margin: 4px 0; }
.trace-foot { font-size: var(--fs-xs); color: var(--ink-faint); margin-top: 6px; }
.head-actions .link.on { color: var(--rose-600); font-weight: 600; }

/* 设置行 */
.settings {
  display: flex; align-items: center; gap: 12px; flex-wrap: wrap;
  padding: 8px 14px; border-bottom: 1px solid var(--border); background: var(--bg);
  font-size: var(--fs-xs); color: var(--ink-soft);
}
.settings label { display: inline-flex; align-items: center; gap: 4px; cursor: pointer; }
.settings .link { margin-left: auto; border: 0; background: none; color: var(--rose-600); cursor: pointer; }
.settings .link:disabled { color: var(--ink-faint); cursor: not-allowed; }

/* 未进 prompt 的候选 */
.trace-hit.unused { opacity: .45; }
.trace-prompt { margin-top: 6px; }
.trace-prompt summary { font-size: var(--fs-xs); color: var(--rose-600); cursor: pointer; }
.trace-prompt pre {
  max-height: 180px; overflow: auto; margin: 6px 0 0; padding: 8px;
  background: var(--bg-deep); border-radius: var(--radius-sm);
  font-size: 11px; line-height: 1.5; white-space: pre-wrap; word-break: break-word;
}

.trace-link {
  align-self: flex-start; margin: 4px 0 0; padding: 0; border: 0; background: none;
  color: var(--rose-600); font-size: var(--fs-xs); cursor: pointer; text-decoration: underline dotted;
}

.tool-row { display: flex; align-items: baseline; gap: 8px; font-size: 11px; padding: 2px 0; }
.tool-name { color: var(--rose-600); font-weight: 600; }
.tool-args { color: var(--ink-soft); }
.tool-ms { margin-left: auto; color: var(--ink-faint); }

/* 方案模式 */
.plan-bar {
  display: flex; align-items: center; gap: 10px; flex-wrap: wrap;
  padding: 8px 14px; border-top: 1px solid var(--border); background: var(--rose-50);
  font-size: var(--fs-xs); color: var(--ink-soft);
}
.pb-title { font-weight: 600; color: var(--rose-600); }
.pb-slots { display: flex; gap: 6px; flex-wrap: wrap; }
.slot { padding: 1px 8px; border-radius: var(--radius-pill); background: var(--surface); color: var(--ink-faint); border: 1px solid var(--border); }
.slot.on { color: var(--rose-600); border-color: var(--rose-200); background: #fff; }
.pb-exit { margin-left: auto; border: 0; background: none; color: var(--ink-faint); cursor: pointer; font-size: var(--fs-xs); }
.plan-card { margin-top: 6px; border: 1px solid var(--rose-100); border-radius: var(--radius-sm); overflow: hidden; }
.plan-card table { width: 100%; border-collapse: collapse; font-size: var(--fs-xs); }
.plan-card td, .plan-card th { padding: 4px 8px; border-bottom: 1px solid var(--border); text-align: left; }
.plan-card th { background: var(--bg); color: var(--ink-soft); font-weight: 600; }
</style>
