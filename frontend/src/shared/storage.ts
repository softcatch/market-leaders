import { useMemo, useSyncExternalStore } from 'react'

// 브라우저 저장소의 값을 여러 부품이 함께 본다. 저장할 수 없으면 화면을 닫을 때까지 메모리에 둔다
const memory = new Map<string, string>()
const listeners = new Set<() => void>()

function read(key: string) {
  try {
    return memory.get(key) ?? localStorage.getItem(key)
  } catch {
    return null
  }
}

function parse(text: string | null): unknown {
  try {
    return JSON.parse(text ?? 'null')
  } catch {
    return null
  }
}

export const load = (key: string) => parse(read(key))

// 브라우저에 저장했으면 true, 메모리에만 두었으면 false를 돌려준다
export function save(key: string, value: unknown): boolean {
  const text = JSON.stringify(value)
  let saved = true
  try {
    localStorage.getItem(key) // 읽지 못하는데 쓰면 화면이 모르는 기존 저장값을 덮는다
    localStorage.setItem(key, text)
    memory.delete(key)
  } catch {
    memory.set(key, text)
    saved = false
  }
  listeners.forEach((listener) => listener())
  return saved
}

function subscribe(listener: () => void) {
  listeners.add(listener)
  window.addEventListener('storage', listener) // 다른 탭에서 바꿨을 때
  return () => {
    listeners.delete(listener)
    window.removeEventListener('storage', listener)
  }
}

// 저장값은 손상됐을 수 있으므로 check가 쓸 수 있는 값으로 바꾼다
export function useSaved<T>(key: string, check: (saved: unknown) => T): T {
  const text = useSyncExternalStore(subscribe, () => read(key))
  return useMemo(() => check(parse(text)), [text, check])
}
