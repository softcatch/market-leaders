import { useEffect, useId, useRef, useState } from 'react'
import type { StockSort } from './api/types.ts'
import { COLUMNS, saveColumns, useColumns } from './columns.ts'

// 종목 표의 "열 선택". 휴대폰에서는 table.css가 숨긴다
export function ColumnMenu({ sortKey, sector }: { sortKey: StockSort; sector: boolean }) {
  const columns = useColumns()
  const [open, setOpen] = useState(false)
  const box = useRef<HTMLDivElement>(null)
  const button = useRef<HTMLButtonElement>(null)
  const id = useId()

  useEffect(() => {
    if (!open) return
    const onPointerDown = ({ target }: PointerEvent) => !box.current!.contains(target as Node) && setOpen(false)
    const onKeyDown = ({ key }: KeyboardEvent) => {
      if (key !== 'Escape') return
      setOpen(false)
      button.current!.focus()
    }
    document.addEventListener('pointerdown', onPointerDown)
    document.addEventListener('keydown', onKeyDown)
    return () => {
      document.removeEventListener('pointerdown', onPointerDown)
      document.removeEventListener('keydown', onKeyDown)
    }
  }, [open])

  return (
    <div className="cols" ref={box}>
      <button type="button" ref={button} aria-expanded={open} aria-controls={id} onClick={() => setOpen(!open)}>
        열 선택
      </button>
      <section className="pop" id={id} hidden={!open} aria-label="열 선택">
        <h2>열 선택</h2>
        {COLUMNS.filter(({ key }) => sector || key !== 'sector').map(({ key, saved, label }) => {
          const checked = columns.includes(saved)
          return (
            <label key={key}>
              <input
                type="checkbox"
                checked={checked}
                onChange={() => saveColumns(checked ? columns.filter((column) => column !== saved) : [...columns, saved])}
              />{' '}
              {label}
              {!checked && key === sortKey && <small>정렬 중이라 보입니다</small>}
            </label>
          )
        })}
        <p>종목, 현재가, RS, 신고가까지는 항상 보입니다.</p>
      </section>
    </div>
  )
}
