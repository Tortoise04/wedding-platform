<template>
  <!-- 「小缘」浮窗：右下角一个按钮，点开是对话面板。
       没有登录时只给登录入口（对话接口要登录），不假装能聊。 -->
  <div v-if="!onLoginPage" class="agent-dock">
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
            <button v-if="messages.length" class="link" title="开始新对话" @click="reset">新对话</button>
            <button class="icon" title="收起" @click="open = false">×</button>
          </div>
        </header>

        <div ref="bodyRef" class="panel-body">
          <!-- 游客 -->
          <div v-if="!loggedIn" class="guest">
            <p>我是小缘。登录后可以问我：平台规则、怎么选服务、婚礼怎么安排。</p>
            <button class="primary" @click="goLogin">去登录</button>
            <p class="hint">登录后还能让我按预算和城市帮你挑服务。</p>
          </div>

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
import { agentChat } from '@/api/agent'

const route = useRoute()
const router = useRouter()

const open = ref(false)
const input = ref('')
const loading = ref(false)
const messages = ref([])
const bodyRef = ref(null)
const conversationId = ref(Number(sessionStorage.getItem('agent_conv') || 0) || null)

const loggedIn = computed(() => !!getToken())
const onLoginPage = computed(() => route.path.startsWith('/login'))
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
  messages.value.push({ role: 'user', content: text })
  input.value = ''
  loading.value = true
  scrollBottom()
  try {
    const data = await agentChat({ message: text, conversationId: conversationId.value })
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

function reset() {
  messages.value = []
  conversationId.value = null
  sessionStorage.removeItem('agent_conv')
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
.who small { display: block; font-size: var(--fs-xs); color: var(--ink-faint); }
.head-actions { display: flex; align-items: center; gap: 8px; }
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
</style>
