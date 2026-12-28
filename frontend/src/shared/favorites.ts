import { load, save, useSaved } from './storage.ts'

const KEY = 'ml.fav'
export const FAV_MAX = 100

const toCodes = (saved: unknown): string[] =>
  Array.isArray(saved) ? saved.filter((code) => typeof code === 'string') : []

export const useFavorites = () => useSaved(KEY, toCodes)

export const setFavorites = (codes: string[]) => save(KEY, codes)

export function toggleFavorite(code: string): 'added' | 'removed' | 'full' {
  // 다른 탭에서 담은 종목을 지우지 않도록 저장된 값을 다시 읽는다
  const codes = toCodes(load(KEY))
  if (codes.includes(code)) {
    setFavorites(codes.filter((saved) => saved !== code))
    return 'removed'
  }
  if (codes.length >= FAV_MAX) return 'full'
  setFavorites([...codes, code])
  return 'added'
}
