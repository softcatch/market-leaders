import type { ReactNode } from 'react'
import { moveFocusToMain } from './moveFocusToMain.ts'
import { firstDir, isText, reverse, type SortOf } from './sortStocks.ts'

type Props<K extends string> = {
  sort: SortOf<K>
  options: readonly (readonly [K, string])[]
  onSort: (sort: SortOf<K>) => void
  children?: ReactNode
}

// 표 위의 정렬 목록과 방향 단추. 종목 표와 주도주 보드가 함께 쓴다
export function SortMenu<K extends string>({ sort, options, onSort, children }: Props<K>) {
  const directions = isText(sort.key) ? ['가나다순', '가나다 역순'] : ['낮은 순', '높은 순']
  return (
    <div className="msort" ref={moveFocusToMain}>
      <label>
        정렬{' '}
        <select
          value={sort.key}
          onChange={(e) => {
            const key = e.target.value as K
            onSort({ key, dir: firstDir(key) })
          }}
        >
          {options.map(([key, label]) => (
            <option key={key} value={key}>
              {label}
            </option>
          ))}
          {/* 산업군이 없는 목록에서는 이 기준으로 정렬 중일 때만 보인다 */}
          {sort.key === 'sector' && options.every(([key]) => key !== 'sector') && <option value="sector">산업군</option>}
        </select>
      </label>
      <button type="button" onClick={() => onSort(reverse(sort))}>
        {directions[sort.dir === 'asc' ? 0 : 1]}
      </button>
      {children}
    </div>
  )
}
