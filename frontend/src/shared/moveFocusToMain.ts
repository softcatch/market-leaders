// 돌려준 함수는 상자가 DOM에서 빠지기 직전에 불린다. 그릴 때마다 불리지 않도록 컴포넌트 밖에 둔다
export const moveFocusToMain = (box: HTMLElement | null) => () => {
  if (box?.contains(document.activeElement)) document.querySelector('main')?.focus({ preventScroll: true })
}
