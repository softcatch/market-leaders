import { useSyncExternalStore } from 'react'

type Toast = { message: string; undo?: () => void }

let toast: Toast | null = null
let timer: ReturnType<typeof setTimeout> | undefined
const listeners = new Set<() => void>()

function change(next: Toast | null) {
  clearTimeout(timer)
  toast = next
  listeners.forEach((listener) => listener())
}

export function showToast(message: string, undo?: () => void) {
  change({ message, undo })
  timer = setTimeout(hideToast, 6000)
}

export const hideToast = () => change(null)

function subscribe(listener: () => void) {
  listeners.add(listener)
  return () => listeners.delete(listener)
}

export const useToast = () => useSyncExternalStore(subscribe, () => toast)
