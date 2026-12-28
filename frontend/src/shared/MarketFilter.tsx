import { useMarket } from './market.ts'

const OPTIONS = [
  ['ALL', '전체'],
  ['KOSPI', '코스피'],
  ['KOSDAQ', '코스닥'],
] as const

export function MarketFilter() {
  const [market, setMarket] = useMarket()
  return (
    <div className="seg" role="group" aria-label="시장">
      {OPTIONS.map(([value, label]) => (
        <button key={value} type="button" aria-pressed={value === market} onClick={() => setMarket(value)}>
          {label}
        </button>
      ))}
    </div>
  )
}
