import { load, save, useSaved } from './storage.ts'

const KEY = 'ml.fav'
export const FAV_MAX = 100

// 형식이 틀리거나 중복된 값은 버린다. 100개 제한과 담은 개수가 모두 이 결과를 센다
const toCodes = (saved: unknown): string[] =>
  Array.isArray(saved)
    ? [...new Set(saved.filter((code) => typeof code === 'string' && /^[0-9A-Z]{6}$/.test(code)))]
    : []

export const useFavorites = () => useSaved(KEY, toCodes)

export const setFavorites = (codes: string[]) => save(KEY, codes)

export function addFavorite(code: string): 'added' | 'kept' | 'full' {
  // 다른 탭에서 담은 종목을 지우지 않도록 저장된 값을 다시 읽는다
  const codes = toCodes(load(KEY))
  if (codes.includes(code)) return 'kept'
  if (codes.length >= FAV_MAX) return 'full'
  setFavorites([...codes, code])
  return 'added'
}

export const removeFavorite = (code: string) => setFavorites(toCodes(load(KEY)).filter((saved) => saved !== code))

export function toggleFavorite(code: string): 'added' | 'removed' | 'full' {
  const outcome = addFavorite(code)
  if (outcome !== 'kept') return outcome
  removeFavorite(code)
  return 'removed'
}
