<template>
  <div class="cover" :class="{ 'cover--empty': broken }" :style="ratioStyle">
    <img
      v-show="!broken"
      class="cover-img"
      :src="src"
      :alt="alt"
      loading="lazy"
      decoding="async"
      @error="onError"
    />
    <span v-if="eyebrow" class="cover-eyebrow">{{ eyebrow }}</span>
  </div>
</template>

<script setup>
import { ref, computed, watch } from 'vue'
import { coverFor, categoryName } from '@/lib/imagery'

const props = defineProps({
  service: { type: Object, default: () => ({}) },
  ratio: { type: [String, Number], default: '4 / 3' },
  // 同页内去重：传该卡在本分类里的序号，覆盖按 id 取模，避免一页里同一张图重复出现
  seed: { type: Number, default: null }
})

// 商家上传的封面：非空字符串才用；空白串/非字符串一律当作没传
const uploadedSrc = computed(() => {
  const url = props.service?.coverUrl
  return typeof url === 'string' && url.trim() ? url.trim() : ''
})
// 静态兜底图：seed 只影响这张兜底图，不影响上传封面
const fallbackSrc = computed(() => coverFor(props.seed === null ? props.service : { ...props.service, id: props.seed }))

// 上传封面加载失败后置 true：src 自动切到静态兜底图；兜底图再失败才进入 broken 占位
const fallbackTried = ref(false)
const broken = ref(false)

const src = computed(() => (uploadedSrc.value && !fallbackTried.value ? uploadedSrc.value : fallbackSrc.value))
const eyebrow = computed(() => categoryName(props.service?.categoryId))
const alt = computed(() => `${eyebrow.value}实拍：${props.service?.name || '婚礼服务'}`)
const ratioStyle = computed(() => ({ aspectRatio: typeof props.ratio === 'number' ? String(props.ratio) : props.ratio }))

// 失败分两级：上传封面挂了先退回静态图；已在使用静态图（或没传封面）再挂才显示 broken 占位
function onError() {
  if (uploadedSrc.value && !fallbackTried.value && fallbackSrc.value !== uploadedSrc.value) {
    fallbackTried.value = true
    return
  }
  broken.value = true
}

// 换服务（coverUrl / categoryId / id 变）或换 seed 时重置回退状态，不能卡在上一个服务的失败态
watch(uploadedSrc, () => {
  fallbackTried.value = false
  broken.value = false
})
// 兜底图本身变了（id/categoryId/seed 变化）就允许重新尝试，避免一次失败后永远占位
watch(fallbackSrc, () => {
  broken.value = false
})
</script>

<style scoped>
.cover {
  position: relative;
  width: 100%;
  overflow: hidden;
  background: var(--bg-deep);
  /* 圆角只由卡片 .svc 裁切一次：双重圆角在分数像素宽度下会露白缝 */
  border-radius: inherit;
  margin: 0;
}
.cover--empty {
  background-image: linear-gradient(150deg, var(--bg) 0%, var(--bg-deep) 55%, color-mix(in srgb, var(--bg-deep) 86%, var(--rose-300)) 100%);
}
.cover-img {
  display: block;
  width: 100%;
  height: 100%;
  object-fit: cover;
  transition: transform .5s ease;
}
.cover-eyebrow {
  position: absolute;
  top: var(--space-4);
  left: var(--space-4);
  padding: var(--space-1) var(--space-3);
  border-radius: var(--radius-pill);
  /* 不透明底色：design_audit 不会把半透明底色与照片合成，rgba 会被判成对 --bg-deep 的 1.16:1 */
  background: color-mix(in srgb, var(--ink) 84%, #fff);
  color: #fff;
  font-size: var(--fs-xs);
  line-height: var(--lh-ui);
  letter-spacing: .04em;
  text-shadow: 0 1px 2px rgba(0, 0, 0, .3);
}
</style>
