export function StockMark({ name }: { name: string }) {
  return (
    <span className="mark" aria-hidden="true">
      {name[0]}
    </span>
  )
}
