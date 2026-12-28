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
          onClick={() => {
            undo()
            hideToast()
          }}
        >
          취소
        </button>
      )}
    </div>
  )
}
