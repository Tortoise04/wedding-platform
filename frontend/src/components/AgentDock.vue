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
            <button class="link" title="历史对话" @click="toggleHistory">历史</button>
            <button v-if="messages.length && !showHistory" class="link plus" title="开始新对话" @click="reset">＋</button>
            <button class="icon" title="收起" @click="open = false">×</button>
          </div>
        </header>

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
          <template v-else-if="showHistory">
            <div class="history-head">
              <span>我的历史对话</span>
              <button class="link" @click="showHistory = false">返回</button>
            </div>
            <p v-if="!history.length" class="empty">还没有历史对话，问一句就有了。</p>
            <button v-for="c in history" :key="c.id" class="history-item" @click="openConversation(c.id)">
              <span class="hi-title">{{ c.title || '未命名会话' }}</span>
              <span class="hi-meta">{{ c.messageCount }} 条 · {{ fmtTime(c.updatedAt) }}</span>
              <span v-if="c.lastMessage" class="hi-last">{{ c.lastMessage }}</span>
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
import { nextTick, ref, computed } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { getToken, getRole } from '@/store/auth'
import { agentChat, agentPlanChat, getConversation, getMessageTrace, listConversations } from '@/api/agent'

const route = useRoute()
const router = useRouter()

const open = ref(false)
const input = ref('')
const loading = ref(false)
const messages = ref([])
const bodyRef = ref(null)
const showHistory = ref(false)
const history = ref([])
const traceEnabled = ref(false)
const settingsOpen = ref(false)
const personalize = ref(localStorage.getItem('agent_personalize') !== '0')
const planMode = ref(false)
const planSlots = ref({})
const lastTrace = ref(null)
const traceTotal = computed(() => (lastTrace.value?.steps || []).reduce((a, s) => a + (s.ms || 0), 0))
const conversationId = ref(Number(sessionStorage.getItem('agent_conv') || 0) || null)

const loggedIn = computed(() => !!getToken())
// 登录页不显示；管理端「小缘监控」是监督页面，浮窗会挡表格，也不显示
const hidden = computed(() => route.path.startsWith('/login') || route.path === '/admin/agent')
const role = computed(() => getRole())

const quickQuestions = [
  '怎么成为商家？',
  '退款是怎么处理的？',
  '评价为什么会被隐藏？',
  '帮我找 3 万以内的户外场地'
]

const typeLabel = (t) => ({ SERVICE: '服务', EVALUATION: '评价', KB: '规则', ARTICLE: '资讯' }[t] || '资料')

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
    conversationId.value = data.conversationId
    sessionStorage.setItem('agent_conv', String(data.conversationId))
    messages.value.push({ role: 'assistant', content: data.answer, citations: data.citations || [] })
  } catch (e) {
    // http.js 已经弹过提示，这里只兜底一句，避免面板空着
    messages.value.push({ role: 'assistant', content: '刚才没连上，稍后再试一次。', citations: [] })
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

// 进入方案模式：先给一句开场，再让用户随便说
function startPlan() {
  planMode.value = true
  planSlots.value = {}
  messages.value.push({ role: 'assistant', content: '好，我们一步步来。先说说你想在哪座城市办、大概什么时候？预算和人数也可以一起说。' })
  scrollBottom()
}

function exitPlan() {
  planMode.value = false
  messages.value.push({ role: 'assistant', content: '已退出方案模式，还有需要随时叫我。' })
}

// 方案对话：每轮要么追问，要么直接给方案
async function sendPlan(text) {
  messages.value.push({ role: 'user', content: text })
  input.value = ''
  loading.value = true
  scrollBottom()
  try {
    const data = await agentPlanChat({ message: text })
    planSlots.value = data.slots || {}
    if (data.done && data.plan) {
      messages.value.push({
        role: 'assistant',
        content: data.plan.text || '方案生成好了。',
        plan: data.plan
      })
      planMode.value = false
    } else {
      messages.value.push({ role: 'assistant', content: data.question || '再补充一点信息？' })
    }
  } catch (e) {
    messages.value.push({ role: 'assistant', content: '方案这轮没算出来，稍后再试一次。' })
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
  sessionStorage.removeItem('agent_conv')
}

// 历史对话列表
async function toggleHistory() {
  showHistory.value = !showHistory.value
  if (!showHistory.value) return
  try {
    history.value = await listConversations()
  } catch (e) {
    ElMessage.error('历史对话加载失败')
  }
}

// 打开一条历史：把消息灌回面板，会话 id 接着用
async function openConversation(id) {
  try {
    const d = await getConversation(id)
    messages.value = (d.messages || []).map(m => ({ id: m.id, role: m.role, content: m.content, citations: m.citations || [], hasTrace: m.hasTrace }))
    conversationId.value = d.id
    sessionStorage.setItem('agent_conv', String(d.id))
    lastTrace.value = null
    showHistory.value = false
    scrollBottom()
  } catch (e) {
    ElMessage.error('这条对话打不开了')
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
