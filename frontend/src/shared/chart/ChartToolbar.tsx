import { type ReactNode, useEffect, useRef, useState } from 'react'
import { showToast } from '../toast.ts'
import { psychology } from './indicators/psychology.ts'
import {
  type ChartSettings,
  DEFAULTS,
  MAX_LINES,
  problemOf,
  problemOfPeriods,
  saveChartSettings,
  useChartSettings,
} from './settings.ts'
import './ChartToolbar.css'

const FIELDS = [
  { key: 'pn', label: '기간', unit: '봉', min: 5, max: 60 },
  { key: 'ph', label: '과열 기준', unit: '% 이상', min: 1, max: 100 },
  { key: 'pl', label: '침체 기준', unit: '% 이하', min: 0, max: 99 },
] as const

// 추가하는 선의 기간과 색. 기간은 앞에서부터 아직 없는 것을 쓴다
const NEW_PERIODS = [50, 150, 200, 10, 30, 240, 90, 180, 300, 15, 3]
const NEW_COLORS = ['#0b7a75', '#8a6d3b', '#d14b8f', '#3d5a80', '#6b7280', '#94a100']

// React의 onChange는 글자마다 불린다. 다 치고 Enter를 누르거나 칸을 떠날 때 한 번 오는 브라우저의 change를 쓴다
const onCommit = (listener: (event: Event) => void) => (fields: HTMLElement | null) => {
  fields?.addEventListener('change', listener)
  return () => fields?.removeEventListener('change', listener)
}

// children은 왼쪽에 놓을 버튼, unit은 보고 있는 봉의 기간 단위다
export function ChartToolbar({ children, unit }: { children: ReactNode; unit: string }) {
  const settings = useChartSettings()
  const [open, setOpen] = useState<'ma' | 'psy'>()
  // 쳤지만 아직 저장하지 않은 값. 이동평균선의 기간은 몇 번째 선인지를 이름으로 쓴다
  const [typed, setTyped] = useState<Record<string, string | undefined>>({})
  const [error, setError] = useState<{ ma?: string; psy?: string }>({})
  const bar = useRef<HTMLDivElement>(null)

  useEffect(() => {
    const close = () => {
      // 칸이 사라지기 전에 초점을 떼어 친 값을 먼저 반영한다
      if (bar.current!.contains(document.activeElement)) (document.activeElement as HTMLElement).blur()
      setOpen(undefined)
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
    setError({})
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
    if (problem) setError({ psy: problem })
    else apply({ ...settings, ...values })
  }
  const setLine = (index: number, change: Partial<ChartSettings['ma'][number]>) =>
    apply({ ...settings, ma: settings.ma.map((line, i) => (i === index ? { ...line, ...change } : line)) })
  const commitPeriod = ({ target }: Event) => {
    const { name, value, type } = target as HTMLInputElement
    if (type !== 'number') return
    const period = value === '' ? NaN : Number(value)
    const problem = problemOfPeriods(settings.ma.map((line, i) => (i === Number(name) ? period : line.period)))
    if (problem) setError({ ma: problem })
    else setLine(Number(name), { period })
  }
  const addLine = () => {
    const { ma } = settings
    if (ma.length >= MAX_LINES) return setError({ ma: `선은 ${MAX_LINES}개까지 넣을 수 있습니다.` })
    const period = NEW_PERIODS.find((candidate) => ma.every((line) => line.period !== candidate))!
    apply({ ...settings, ma: [...ma, { period, color: NEW_COLORS[ma.length % NEW_COLORS.length] }] })
  }
  const reset = () => {
    setOpen(undefined)
    if (JSON.stringify(settings) === JSON.stringify(DEFAULTS)) return
    apply(DEFAULTS)
    showToast('차트 설정을 초기화했습니다.', () => apply(settings))
  }

  return (
    <div className="chart-tool" ref={bar}>
      {children}
      <div className="menus">
        {([['ma', '이동평균선'], ['psy', '보조지표']] as const).map(([menu, label]) => (
          <button
            key={menu}
            type="button"
            aria-expanded={open === menu}
            onClick={() => setOpen(open === menu ? undefined : menu)}
          >
            {label}
          </button>
        ))}
        <button type="button" title="이동평균선, 보조지표, 영역 높이를 기본값으로" onClick={reset}>
          초기화
        </button>
      </div>
      <section className="pop" hidden={open !== 'ma'} aria-label="이동평균선 설정">
        <h2>이동평균선</h2>
        <div ref={onCommit(commitPeriod)}>
          {settings.ma.map(({ period, color }, i) => (
            <div className="row" key={i}>
              <input
                type="color"
                value={color}
                aria-label={`${period}일선 색`}
                onChange={({ target }) => setLine(i, { color: target.value })}
              />
              <input
                type="number"
                name={String(i)}
                min={1}
                max={300}
                aria-label="기간"
                value={typed[i] ?? period}
                onChange={({ target }) => setTyped((now) => ({ ...now, [i]: target.value }))}
              />
              <span className="dim">{unit}</span>
              <button type="button" onClick={() => apply({ ...settings, ma: settings.ma.filter((_, k) => k !== i) })}>
                빼기
              </button>
            </div>
          ))}
        </div>
        <p className="err" role="alert">
          {error.ma}
        </p>
        <div className="act">
          <button type="button" onClick={addLine}>
            선 추가
          </button>
          <button type="button" onClick={() => apply({ ...settings, ma: DEFAULTS.ma })}>
            기본값으로 되돌리기
          </button>
        </div>
      </section>
      <section className="pop" hidden={open !== 'psy'} aria-label="보조지표">
        <h2>보조지표</h2>
        <label className="row">
          <input
            type="checkbox"
            checked={settings.psy}
            onChange={({ target }) => saveChartSettings({ ...settings, psy: target.checked })}
          />{' '}
          {psychology.name}
        </label>
        <div ref={onCommit(commit)}>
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
          {error.psy}
        </p>
        <div className="act">
          <button type="button" onClick={() => apply({ ...DEFAULTS, ma: settings.ma, psy: settings.psy, size: settings.size })}>
            기본값으로 되돌리기
          </button>
        </div>
      </section>
    </div>
  )
}
