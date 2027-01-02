import { moveFocusToMain } from './moveFocusToMain.ts'
import { hideToast, useToast } from './toast.ts'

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
