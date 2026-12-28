export const count = (value: number) => Math.round(value).toLocaleString('ko-KR')

export const won = (value: number) => (value >= 1e12 ? `${(value / 1e12).toFixed(1)}조` : `${count(value / 1e8)}억`)

export function rate(value: number | null) {
  if (value === null) return '-'
  // 반올림해서 0이면 부호를 붙이지 않는다
  const rounded = Number(value.toFixed(2))
  return `${rounded > 0 ? '+' : rounded < 0 ? '−' : ''}${Math.abs(value).toFixed(2)}%`
}
