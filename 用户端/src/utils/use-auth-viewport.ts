import { nextTick, onMounted, onUnmounted, ref } from 'vue'

/** 仅收紧登录页的键盘占用空间，不改变输入值、登录方式或认证状态。 */
export function useAuthViewport() {
  const keyboardOpen = ref(false)
  const viewportHeight = ref('100dvh')

  // #ifdef H5
  let fullHeight = 0
  let lastWidth = 0
  let blurTimer: ReturnType<typeof setTimeout> | undefined
  let scrollTimer: ReturnType<typeof setTimeout> | undefined
  function activeInput() {
    const input = document.activeElement as HTMLElement | null
    return input?.matches('input, textarea') && input.closest('.auth-page') ? input : null
  }
  function update() {
    const viewport = window.visualViewport
    // 双指缩放不作为键盘弹出，避免误触发布局变化。
    if (viewport && Math.abs(viewport.scale - 1) > .05) return
    const width = window.innerWidth
    const height = viewport?.height ?? window.innerHeight
    if (Math.abs(lastWidth - width) > 80) fullHeight = window.innerHeight
    lastWidth = width
    if (!fullHeight) fullHeight = window.innerHeight
    fullHeight = Math.max(fullHeight, height)
    const compact = width < 700 && !!activeInput() && fullHeight - height > 120
    const opening = compact && !keyboardOpen.value
    keyboardOpen.value = compact
    viewportHeight.value = compact ? `${Math.round(height)}px` : '100dvh'
    if (opening) {
      void nextTick(() => {
        if (scrollTimer) clearTimeout(scrollTimer)
        scrollTimer = setTimeout(() => {
          const input = activeInput()
          const rect = input?.getBoundingClientRect()
          const top = window.visualViewport?.offsetTop ?? 0
          if (rect && (rect.top < top + 12 || rect.bottom > top + height - 12)) {
            input?.scrollIntoView({ block: 'nearest', behavior: 'auto' })
          }
        }, 120)
      })
    }
  }
  function focusChanged() {
    if (blurTimer) clearTimeout(blurTimer)
    // 输入框间切换时等待焦点稳定，避免闪回宽松布局。
    blurTimer = setTimeout(update, 80)
  }
  onMounted(() => {
    update()
    window.addEventListener('resize', update)
    window.visualViewport?.addEventListener('resize', update)
    document.addEventListener('focusin', focusChanged)
    document.addEventListener('focusout', focusChanged)
  })
  onUnmounted(() => {
    window.removeEventListener('resize', update)
    window.visualViewport?.removeEventListener('resize', update)
    document.removeEventListener('focusin', focusChanged)
    document.removeEventListener('focusout', focusChanged)
    if (blurTimer) clearTimeout(blurTimer)
    if (scrollTimer) clearTimeout(scrollTimer)
  })
  // #endif

  // #ifndef H5
  function keyboardChanged(event: { height: number }) {
    keyboardOpen.value = event.height > 0
  }
  onMounted(() => { uni.onKeyboardHeightChange(keyboardChanged) })
  onUnmounted(() => { uni.offKeyboardHeightChange(keyboardChanged) })
  // #endif

  return { keyboardOpen, viewportHeight }
}
