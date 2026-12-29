import { rate } from '../../shared/format.ts'

export function Rate({ value }: { value: number | null }) {
  const text = rate(value)
  return <span className={text[0] === '+' ? 'up' : text[0] === '−' ? 'down' : 'dim'}>{text}</span>
}

export function RankChange({ value }: { value: number | null }) {
  if (value === null) return '-'
  if (value === 0) return '변동 없음'
  return value > 0 ? <span className="up">▲ {value}</span> : <span className="down">▼ {-value}</span>
}
