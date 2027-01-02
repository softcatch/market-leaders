import type { SectorGroup } from '../../shared/api/queries.ts'
import { averagesOf, barOf, type Condition, DEFINITIONS, errorsOf, UNITS, unitOf } from './screenConditions.ts'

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
  const { name, tip } = DEFINITIONS[key]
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

  const within = (
    <span>
      최근 {input('within', '기간')} {unit.period} 이내에
    </span>
  )
  const minCount = () => <span>{input('minCount', '횟수, 비우면 1번', 'numeric', '1')} 번 이상</span>

  const controls = () => {
    switch (key) {
      case 'candle':
        return (
          <>
            <span>{select('candle', '캔들', [BULLISH, BEARISH])} 이</span>
            {minCount()}
          </>
        )
      case 'volume':
        return (
          <>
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
            <span>
              {input('rate', '등락률', 'text')} % 이상인 {barOf(values)}이
            </span>
            {minCount()}
          </>
        )
      case 'bullishStreak':
        return (
          <span>
            양봉이 {input('min', '연속 기간')} {unit.count} 이상 이어진 적이 있음
          </span>
        )
      case 'risingStreak':
        return (
          <span>
            종가가 {input('min', '연속 기간')} {unit.count} 이상 연속으로 오른 적이 있음
          </span>
        )
      case 'psychology':
        return (
          <span>
            투자심리도가 {input('value', '투자심리도')} %{' '}
            {select('side', '이상 또는 이하', [
              ['min', '이상'],
              ['max', '이하'],
            ])}{' '}
            인 {barOf(values)}이 있음
          </span>
        )
      case 'rs':
        return <span>RS가 {input('min', 'RS')} 이상인 날이 있음</span>
      case 'gap':
        return <span>신고가까지 {input('max', '신고가까지 남은 거리')} % 이하로 남은 날이 있음</span>
      case 'aboveMa50':
        return (
          <span>
            종가가 {select('average', '이동평균선', averages(averagesOf(values), '선'))} 보다 위인 {barOf(values)}이 있음
          </span>
        )
      case 'goldenCross': {
        const longs = averagesOf(values).filter((average) => Number(average) > Number(values.short))
        return (
          <>
            <span>{select('short', '짧은 이동평균선', averages(averagesOf(values).slice(0, -1), '선'))} 이</span>
            <span>{select('long', '긴 이동평균선', averages(longs, '선'))} 을 위로 넘음,</span>
            <span>
              넘은 지 {input('min', '넘은 지, 비우면 1', 'numeric', '1')} {unit.count} 이상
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
      </div>
      <div className="ctl">
        {values.within !== undefined && within}
        {controls()}
      </div>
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
