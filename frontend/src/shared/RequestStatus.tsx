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

export const LoadError = ({ onRetry }: RetryProps) => (
  <div className="none" role="alert">
    데이터를 불러오지 못했습니다.
    <Retry onRetry={onRetry} />
  </div>
)

export const StockUnavailable = () => (
  <div className="none" role="status">
    볼 수 없는 종목입니다.
  </div>
)

// 검색 결과 목록 자리(.hits) 안에 놓는다
export const SearchError = ({ onRetry }: RetryProps) => (
  <p role="alert">
    검색하지 못했습니다.
    <Retry onRetry={onRetry} />
  </p>
)
