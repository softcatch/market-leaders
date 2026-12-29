import { hideToast, useToast } from './toast.ts'

// 돌려준 함수는 버튼이 DOM에서 빠지기 직전에 불린다. 그릴 때마다 불리지 않도록 컴포넌트 밖에 둔다
const moveFocusToMain = (button: HTMLButtonElement) => () => {
  if (button === document.activeElement) document.querySelector('main')?.focus({ preventScroll: true })
}

export function Toast() {
  const toast = useToast()
  const undo = toast?.undo
  return (
    <div className="note" role="status" hidden={!toast}>
      <span>{toast?.message}</span>
      {undo && (
        <button
          type="button"
          ref={moveFocusToMain}
          onClick={() => {
            // 먼저 닫아야 undo가 띄운 새 안내가 지워지지 않는다
            hideToast()
            undo()
          }}
        >
          취소
        </button>
      )}
    </div>
  )
}
