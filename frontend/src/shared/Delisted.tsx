export function Delisted({ isDelisted }: { isDelisted: boolean }) {
  return isDelisted && <span className="new">상장폐지</span>
}
