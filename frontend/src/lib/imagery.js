import { reactive } from 'vue'

// 图片资产契约：路径与命名由资产侧固定，这里只做映射，不校验落盘。
// 分类主数据以 GET /api/categories 为准：1 套餐 / 2 场地 / 3 司仪 / 4 摄影 / 5 婚纱 / 6 婚车。
// 静态表只作两用：① 接口未就绪或失败时的名称兜底；② 封面图目录 slug（资产目录固定，必须静态）。
export const CATEGORY_SLUG = { 1: 'package', 2: 'venue', 3: 'host', 4: 'photo', 5: 'dress', 6: 'car' }
export const CATEGORY_NAME = { 1: '套餐', 2: '场地', 3: '司仪', 4: '摄影', 5: '婚纱', 6: '婚车' }

const FALLBACK_SLUG = 'package'
const FALLBACK_NAME = '套餐'
const VARIANTS = 5

// 接口注册的分类名称表：App.vue 启动时拉 /api/categories 后写入。
// 用 reactive 是为了让已渲染的封面角标/面包屑在接口返回后自动更新，不再单靠硬编码。
const registeredNames = reactive({})

export function registerCategories(list) {
  if (!Array.isArray(list)) return
  for (const key of Object.keys(registeredNames)) delete registeredNames[key]
  for (const c of list) {
    const id = Number(c?.id)
    const name = typeof c?.name === 'string' ? c.name.trim() : ''
    if (Number.isFinite(id) && name) registeredNames[id] = name
  }
}

export function categorySlug(categoryId) {
  return CATEGORY_SLUG[Number(categoryId)] || FALLBACK_SLUG
}

export function categoryName(categoryId) {
  const id = Number(categoryId)
  // 接口注册名优先；接口没覆盖到（拉取失败/新分类）再退回静态兜底
  return registeredNames[id] || CATEGORY_NAME[id] || FALLBACK_NAME
}

// 同一 id 必须稳定映射到同一张图
export function coverFor(service) {
  const id = Number(service?.id)
  const n = (Number.isFinite(id) ? Math.abs(Math.trunc(id)) % VARIANTS : 0) + 1
  return `/img/${categorySlug(service?.categoryId)}/${n}.jpg`
}

export const heroImages = ['/img/hero/1.jpg', '/img/hero/2.jpg', '/img/hero/3.jpg']
export const newsImages = ['/img/news/1.jpg', '/img/news/2.jpg', '/img/news/3.jpg']

export function newsImageFor(index) {
  return newsImages[Math.abs(Number(index) || 0) % newsImages.length]
}
