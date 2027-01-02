import { useEffect } from 'react'
import { Link, NavLink, Outlet, ScrollRestoration, useLocation } from 'react-router'
import { StockSearch } from '../features/stock/StockSearch.tsx'
import { gtag } from '../shared/analytics.ts'
import { Toast } from '../shared/Toast.tsx'
import { useDateLink } from '../shared/date/useAsOf.ts'

export function Layout() {
  const { pathname } = useLocation()
  const withDate = useDateLink()

  // ScrollRestoration은 데이터가 오기 전에 한 번만 되돌린다. 새로고침한 화면은 브라우저가 되돌리게 둔다
  useEffect(() => {
    window.history.scrollRestoration = 'auto'
  }, [])

  // 주소의 ? 뒤에는 사용자가 넣은 값이 있어 경로만 보낸다
  useEffect(() => {
    gtag('set', { page_location: window.location.origin + pathname })
    gtag('event', 'page_view')
  }, [pathname])

  return (
    <>
      <header className="top">
        <div className="wrap">
          <Link className="brand" to={withDate('/')}>
            마켓리더스
          </Link>
          <nav className="nav" aria-label="주요 메뉴">
            <NavLink to={withDate('/')}>주도주</NavLink>
            <NavLink to={withDate('/stocks')}>종목</NavLink>
            <NavLink to={withDate('/screener')}>조건 검색</NavLink>
            <NavLink to={withDate('/sectors')}>산업군</NavLink>
            <NavLink to={withDate('/watchlist')}>관심</NavLink>
          </nav>
          <StockSearch key={pathname} />
        </div>
      </header>
      <main className="wrap" tabIndex={-1}>
        <Outlet />
      </main>
      <footer className="wrap">
        <div className="foot">
          <p>
            출처: 금융위원회 <a href="https://www.data.go.kr/data/15094808/openapi.do">주식시세정보</a>,{' '}
            <a href="https://www.data.go.kr/data/15094775/openapi.do">KRX상장종목정보</a>,{' '}
            <a href="https://www.data.go.kr/data/15094807/openapi.do">지수시세정보</a>(공공데이터포털, 공공누리 제1유형). 원자료를 가공했습니다.
          </p>
          <p>투자 권유가 아니며 데이터가 지연되거나 틀릴 수 있습니다.</p>
          <p>
            방문 통계에 Google Analytics를 씁니다. <Link to={withDate('/privacy')}>개인정보처리방침</Link>
          </p>
          <p>© 2027 마켓리더스</p>
        </div>
      </footer>
      <Toast />
      <ScrollRestoration />
    </>
  )
}
