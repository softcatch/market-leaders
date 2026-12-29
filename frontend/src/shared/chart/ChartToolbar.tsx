import { type ReactNode, useEffect, useRef, useState } from 'react'
import { showToast } from '../toast.ts'
import { psychology } from './indicators/psychology.ts'
import { type ChartSettings, DEFAULTS, problemOf, saveChartSettings, useChartSettings } from './settings.ts'
import './ChartToolbar.css'

const FIELDS = [
  { key: 'pn', label: '기간', unit: '봉', min: 5, max: 60 },
  { key: 'ph', label: '과열 기준', unit: '% 이상', min: 1, max: 100 },
  { key: 'pl', label: '침체 기준', unit: '% 이하', min: 0, max: 99 },
] as const

// children은 왼쪽에 놓을 버튼이다
export function ChartToolbar({ children }: { children: ReactNode }) {
  const settings = useChartSettings()
  const [open, setOpen] = useState(false)
  // 쳤지만 아직 저장하지 않은 값
  const [typed, setTyped] = useState<{ pn?: string; ph?: string; pl?: string }>({})
  const [error, setError] = useState('')
  const bar = useRef<HTMLDivElement>(null)

  useEffect(() => {
    const close = () => {
      // 칸이 사라지기 전에 초점을 떼어 친 값을 먼저 반영한다
      if (bar.current!.contains(document.activeElement)) (document.activeElement as HTMLElement).blur()
      setOpen(false)
    }
    const onKeyDown = ({ key }: KeyboardEvent) => key === 'Escape' && close()
    const onPointerDown = ({ target }: PointerEvent) => !bar.current!.contains(target as Node) && close()
    document.addEventListener('keydown', onKeyDown)
    document.addEventListener('pointerdown', onPointerDown)
    return () => {
      document.removeEventListener('keydown', onKeyDown)
      document.removeEventListener('pointerdown', onPointerDown)
    }
  }, [])

  const apply = (next: ChartSettings) => {
    setTyped({})
    setError('')
    saveChartSettings(next)
  }
  const commit = ({ target }: Event) => {
    const { name, value } = target as HTMLInputElement
    const numberOf = (key: 'pn' | 'ph' | 'pl') => {
      const text = key === name ? value : (typed[key] ?? settings[key])
      return text === '' ? NaN : Number(text)
    }
    const values = { pn: numberOf('pn'), ph: numberOf('ph'), pl: numberOf('pl') }
    const problem = problemOf(values)
    if (problem) setError(problem)
    else apply({ ...settings, ...values })
  }
  const reset = () => {
    setOpen(false)
    if (JSON.stringify(settings) === JSON.stringify(DEFAULTS)) return
    apply(DEFAULTS)
    showToast('차트 설정을 초기화했습니다.', () => apply(settings))
  }

  return (
    <div className="chart-tool" ref={bar}>
      {children}
      <div className="menus">
        <button type="button" aria-expanded={open} onClick={() => setOpen(!open)}>
          보조지표
        </button>
        <button type="button" title="이동평균선, 보조지표, 영역 높이를 기본값으로" onClick={reset}>
          초기화
        </button>
      </div>
      <section className="pop" hidden={!open} aria-label="보조지표">
        <h2>보조지표</h2>
        <label className="row">
          <input
            type="checkbox"
            checked={settings.psy}
            onChange={({ target }) => saveChartSettings({ ...settings, psy: target.checked })}
          />{' '}
          {psychology.name}
        </label>
        {/* React의 onChange는 글자마다 불린다. 다 치고 Enter를 누르거나 칸을 떠날 때 한 번 오는 브라우저의 change를 쓴다 */}
        <div
          ref={(fields) => {
            fields?.addEventListener('change', commit)
            return () => fields?.removeEventListener('change', commit)
          }}
        >
          {FIELDS.map(({ key, label, unit, min, max }) => (
            <div className="row" key={key}>
              <label htmlFor={`chart-${key}`}>{label}</label>
              <input
                type="number"
                id={`chart-${key}`}
                name={key}
                min={min}
                max={max}
                value={typed[key] ?? settings[key]}
                onChange={({ target }) => setTyped((now) => ({ ...now, [key]: target.value }))}
              />
              <span className="dim">{unit}</span>
            </div>
          ))}
        </div>
        <p className="err" role="alert">
          {error}
        </p>
        <div className="act">
          <button type="button" onClick={() => apply({ ...DEFAULTS, psy: settings.psy, size: settings.size })}>
            기본값으로 되돌리기
          </button>
        </div>
      </section>
    </div>
  )
}
