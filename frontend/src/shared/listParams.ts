import { useSearchParams } from 'react-router'

type Dir = 'asc' | 'desc'

// 목록에서 고른 값을 주소에 둔다. 주소는 사용자가 바꿀 수 있으므로 허용한 값만 돌려주고, 나머지는 기본값으로 본다
export function useListParams() {
  const [params, setParams] = useSearchParams()

  const oneOf = <T extends string>(name: string, allowed: readonly T[], fallback: T) =>
    allowed.find((value) => value === params.get(name)) ?? fallback

  // 무엇을 바꾸든 이전 쪽 번호는 버린다
  const write = (changes: Record<string, string | number | undefined>, flushSync: boolean) =>
    setParams(
      (next) => {
        next.delete('page')
        for (const [name, value] of Object.entries(changes)) {
          if (value === undefined) next.delete(name)
          else next.set(name, String(value))
        }
        return next
      },
      { replace: true, preventScrollReset: true, flushSync },
    )
  // 바로 다시 그려, 이어서 누른 클릭이 옛 값을 쓰지 않게 한다
  const set = (changes: Record<string, string | number | undefined>) => write(changes, true)

  const page = params.get('page') ?? ''
  return {
    has: (name: string) => params.has(name),
    oneOf,
    // 정렬 기준이 틀리면 방향도 함께 기본값이다
    sortOf: <K extends string>(keys: readonly K[]): { key: K | 'rs'; dir: Dir } => {
      const key = keys.find((value) => value === params.get('sort'))
      return key ? { key, dir: oneOf('dir', ['asc', 'desc'], 'desc') } : { key: 'rs', dir: 'desc' }
    },
    // 서버의 정수 범위를 넘지 않게 4자리까지만 받는다
    page: /^[1-9]\d{0,3}$/.test(page) ? Number(page) : 1,
    set,
    setSort: ({ key, dir }: { key: string; dir: Dir }) => set({ sort: key, dir }),
    // useEffect에서 부른다. 그 안에서는 flushSync를 쓸 수 없다
    clearPage: () => write({}, false),
  }
}
