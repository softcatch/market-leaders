import { useQueryClient } from '@tanstack/react-query'
import { tradingDatesQuery } from './api/queries.ts'

type RetryProps = { onRetry: () => void }

const Retry = ({ onRetry }: RetryProps) => (
  <button type="button" className="retry" onClick={() => onRetry()}>
    다시 시도
  </button>
)

export const Loading = () => (
  <div className="none" role="status">
    불러오는 중입니다.
  </div>
)

// 돌려준 함수는 상자가 DOM에서 빠지기 직전에 불린다. 그릴 때마다 불리지 않도록 컴포넌트 밖에 둔다
const moveFocusToMain = (box: HTMLDivElement) => () => {
  if (box.contains(document.activeElement)) document.querySelector('main')?.focus({ preventScroll: true })
}

export const LoadError = ({
  onRetry,
  message = '데이터를 불러오지 못했습니다.',
}: RetryProps & { message?: string }) => {
  const client = useQueryClient()
  const retry = () => {
    onRetry()
    // 날짜 칸이 쓰는 거래일 목록도 실패했으면 함께 다시 받는다. active는 지금 화면에서 쓰는 요청만 고른다
    void client.refetchQueries({
      queryKey: tradingDatesQuery().queryKey,
      type: 'active',
      predicate: ({ state }) => state.status === 'error',
    })
  }
  return (
    <div className="none" role="alert" ref={moveFocusToMain}>
      {message}
      <Retry onRetry={retry} />
    </div>
  )
}

export const StockUnavailable = () => (
  <div className="none" role="status">
    볼 수 없는 종목입니다.
  </div>
)

// 검색 결과 목록 자리(.hits) 안에 놓는다.
// 다시 실패하면 errorCount가 늘어 문구만 새로 생기고 화면 낭독기가 다시 읽는다. 버튼은 그대로라 초점을 잃지 않는다
export const SearchError = ({ onRetry, errorCount }: RetryProps & { errorCount?: number }) => (
  <p>
    <span key={errorCount} role="alert">
      검색하지 못했습니다.
    </span>
    <Retry onRetry={onRetry} />
  </p>
)
