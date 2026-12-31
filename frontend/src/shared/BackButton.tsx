import { useNavigate } from 'react-router'

// 주소로 바로 열었으면 돌아갈 화면이 없어 그리지 않는다. idx는 라우터가 앱 안에서 이동할 때마다 1씩 늘려 남기는 값이다
export function BackButton() {
  const navigate = useNavigate()
  if (!(window.history.state?.idx > 0)) return null
  return (
    <button type="button" className="back" aria-label="뒤로" title="뒤로" onClick={() => navigate(-1)}>
      <svg viewBox="0 0 20 20" aria-hidden="true">
        <path d="M17 10H3.5M9.5 4 3.5 10l6 6" />
      </svg>
    </button>
  )
}
