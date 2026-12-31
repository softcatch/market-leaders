import { type SyntheticEvent, useState } from 'react'
import { showToast } from '../../shared/toast.ts'
import {
  type Condition, loadScreens, SCREEN_NAME_MAX, SCREENS_MAX, saveScreens, SAVE_FAILED,
} from './screenConditions.ts'

type Props = {
  conditions: Condition[]
  // 틀린 값이 있으면 그 칸을 알리고 false를 돌려준다
  check: () => boolean
  onClose: () => void
}

export function SaveForm({ conditions, check, onClose }: Props) {
  const [name, setName] = useState('')
  const [message, setMessage] = useState('')
  const [sameName, setSameName] = useState(false)

  const say = (next: string, same = false) => {
    setMessage(next)
    setSameName(same)
  }

  const store = (overwrite: boolean) => {
    const trimmed = name.trim()
    if (!trimmed || trimmed.length > SCREEN_NAME_MAX) {
      say(`이름을 1자부터 ${SCREEN_NAME_MAX}자까지 넣어 주세요.`)
      document.getElementById('save-name')?.focus()
      return
    }
    if (!check()) return say('아래 조건의 값을 고친 뒤 저장해 주세요.')
    // 다른 탭에서 저장한 조건을 지우지 않도록 저장된 값을 다시 읽는다
    const screens = loadScreens()
    const index = screens.findIndex((screen) => screen.name === trimmed)
    if (index >= 0 && !overwrite) return say('같은 이름이 있습니다. 덮어쓸까요?', true)
    if (index < 0 && screens.length >= SCREENS_MAX) {
      return say(`${SCREENS_MAX}개까지 저장할 수 있습니다. 하나를 삭제한 뒤 저장해 주세요.`)
    }
    const screen = { name: trimmed, conds: conditions }
    const saved = saveScreens(index < 0 ? [...screens, screen] : screens.with(index, screen))
    onClose()
    showToast(!saved ? SAVE_FAILED : index < 0 ? '지금 조건을 저장했습니다.' : '지금 조건으로 덮어썼습니다.')
  }

  return (
    <form
      className="save"
      id="save-form"
      onSubmit={(event: SyntheticEvent) => {
        event.preventDefault()
        store(false)
      }}
    >
      <label>
        이름{' '}
        <input
          id="save-name"
          value={name}
          maxLength={SCREEN_NAME_MAX}
          placeholder={`${SCREEN_NAME_MAX}자까지`}
          autoComplete="off"
          autoFocus
          aria-describedby="save-message"
          onChange={({ target }) => {
            setName(target.value)
            say('')
          }}
        />
      </label>
      <button className="btn">저장</button>
      <button type="button" className="x" onClick={onClose}>
        닫기
      </button>
      <p id="save-message" role="alert" hidden={!message}>
        {message}
        {sameName && (
          <button type="button" onClick={() => store(true)}>
            덮어쓰기
          </button>
        )}
      </p>
    </form>
  )
}
