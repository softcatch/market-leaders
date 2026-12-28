import { Fragment } from 'react'

type Props = { page: number; totalPages: number; onPage: (page: number) => void }

export function Pages({ page, totalPages, onPage }: Props) {
  if (totalPages <= 1) return null
  const shown = Array.from({ length: totalPages }, (_, i) => i + 1).filter(
    (n) => totalPages <= 7 || n === 1 || n === totalPages || Math.abs(n - page) <= 1,
  )
  return (
    <nav className="pages" aria-label="페이지">
      <button type="button" disabled={page <= 1} onClick={() => onPage(page - 1)}>
        이전
      </button>
      {shown.map((n, i) => (
        <Fragment key={n}>
          {i > 0 && n - shown[i - 1] > 1 && <span>…</span>}
          <button type="button" aria-current={n === page ? 'page' : undefined} onClick={() => onPage(n)}>
            {n}
          </button>
        </Fragment>
      ))}
      <button type="button" disabled={page >= totalPages} onClick={() => onPage(page + 1)}>
        다음
      </button>
    </nav>
  )
}
