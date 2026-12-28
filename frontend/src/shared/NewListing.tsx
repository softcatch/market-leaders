// RS가 없는 종목은 상장(스팩은 합병)한 지 253거래일이 안 된 종목이다
export function NewListing({ rs }: { rs: number | null }) {
  return rs === null && <span className="new">신규 상장</span>
}
