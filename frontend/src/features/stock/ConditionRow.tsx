import type { SectorGroup } from '../../shared/api/queries.ts'
import { averagesOf, type Condition, DEFINITIONS, errorsOf, UNITS, unitOf } from './screenConditions.ts'

type Props = {
  number: number
  condition: Condition
  showErrors: boolean
  sectorGroups: SectorGroup[]
  onChange: (field: string, value: string) => void
  onRemove: () => void
}

type Options = (readonly [value: string, label: string])[]

const BULLISH = ['bullish', '양봉'] as const
const BEARISH = ['bearish', '음봉'] as const

export function ConditionRow({ number, condition, showErrors, sectorGroups, onChange, onRemove }: Props) {
  const [key, values] = condition
  const { name, atDate, tip } = DEFINITIONS[key]
  const unit = unitOf(values)
  const errors = showErrors ? errorsOf(condition) : []
  const errorId = `error-${key}`

  const common = (field: string, label: string) => ({
    value: values[field],
    'aria-label': label,
    'aria-invalid': errors.some((error) => error.field === field),
    'aria-describedby': errorId,
    onChange: ({ target }: { target: { value: string } }) => onChange(field, target.value.trim()),
  })
  const input = (field: string, label: string, inputMode: 'numeric' | 'decimal' | 'text' = 'numeric', placeholder?: string) => (
    <input {...common(field, label)} inputMode={inputMode} placeholder={placeholder} maxLength={8} autoComplete="off" />
  )
  const options = (list: Options) =>
    list.map(([value, label]) => (
      <option key={value} value={value}>
        {label}
      </option>
    ))
  const select = (field: string, label: string, list: Options) => (
    <select {...common(field, label)}>{options(list)}</select>
  )
  const averages = (list: string[], end = ''): Options => list.map((value) => [value, `${value}${unit.average}${end}`])

  const within = (end = '') => (
    <span>
      최근 {input('within', '기간')} {unit.period} 이내{end}
    </span>
  )
  const minCount = () => <span>{input('minCount', '횟수, 비우면 1번', 'numeric', '1')} 번 이상</span>

  const controls = () => {
    switch (key) {
      case 'candle':
        return (
          <>
            {within()}
            <span>{select('candle', '캔들', [BULLISH, BEARISH])} 이</span>
            {minCount()}
          </>
        )
      case 'volume':
        return (
          <>
            {within(',')}
            <span>거래량이 직전 {select('average', '평균 기간', averages(averagesOf(values)))} 평균의</span>
            <span>
              {input('ratio', '평균 대비 거래량', 'decimal')} 배 이상인{' '}
              {select('candle', '캔들', [BULLISH, BEARISH, ['any', '아무 봉']])} 이
            </span>
            {minCount()}
          </>
        )
      case 'change':
        return (
          <>
            {within()}
            <span>
              {input('rate', '등락률', 'text')} % 이상인 {values.interval === 'day' ? '날' : unit.name}이
            </span>
            {minCount()}
          </>
        )
      case 'bullishStreak':
      case 'risingStreak':
        return (
          <>
            {input('min', '연속 기간')}
            {unit.count} 이상
          </>
        )
      case 'psychology':
        return (
          <>
            {input('value', '투자심리도')}%{' '}
            {select('side', '이상 또는 이하', [
              ['min', '이상'],
              ['max', '이하'],
            ])}
          </>
        )
      case 'rs':
        return <>{input('min', 'RS')}이상</>
      case 'gap':
        return <>{input('max', '신고가까지 남은 거리')}% 이하</>
      case 'aboveMa50':
        return `종가가 50${unit.average}선보다 위`
      case 'goldenCross': {
        const longs = averagesOf(values).filter((average) => Number(average) > Number(values.short))
        return (
          <>
            <span>{select('short', '짧은 이동평균선', averages(averagesOf(values).slice(0, -1), '선'))} 이</span>
            <span>{select('long', '긴 이동평균선', averages(longs, '선'))} 을 위로 넘은 지</span>
            <span>
              {input('value', '유지 기간')} {unit.count}{' '}
              {select('side', '이내 또는 이상', [
                ['max', '이내'],
                ['min', '이상'],
              ])}
            </span>
          </>
        )
      }
      case 'sector':
        return (
          <select {...common('id', '산업군')}>
            <option value="">산업군 선택</option>
            {sectorGroups.map((group) => (
              <optgroup key={group.name} label={group.name}>
                {options(group.sectors.map((sector) => [String(sector.id), sector.name]))}
              </optgroup>
            ))}
          </select>
        )
    }
  }

  return (
    <li data-key={key}>
      <div className="name">
        <b>{`${number}. ${name}`}</b>
        {values.interval
          ? select('interval', `${name} 봉 단위`, Object.entries(UNITS).map(([value, { name: label }]) => [value, label]))
          : key !== 'sector' && <span className="badge">일봉</span>}
        {atDate && <small>기준일 기준</small>}
      </div>
      <div className="ctl">{controls()}</div>
      <button type="button" className="x" aria-label={`${name} 조건 빼기`} onClick={onRemove}>
        빼기
      </button>
      <p className="err" id={errorId} role="alert" hidden={errors.length === 0}>
        {errors.map(({ message }) => message).join(' ')}
      </p>
      {tip && <p>{tip(values)}</p>}
    </li>
  )
}
