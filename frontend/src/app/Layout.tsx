import { Link, NavLink, Outlet, useLocation } from 'react-router'
import { StockSearch } from '../features/stock/StockSearch.tsx'
import { Toast } from '../shared/Toast.tsx'

export function Layout() {
  const { pathname } = useLocation()
  return (
    <>
      <header className="top">
        <div className="wrap">
          <Link className="brand" to="/">
            마켓리더스
          </Link>
          <nav className="nav" aria-label="주요 메뉴">
            <NavLink to="/">주도주</NavLink>
            <NavLink to="/stocks">종목</NavLink>
            <NavLink to="/sectors">산업군</NavLink>
            <NavLink to="/watchlist">관심</NavLink>
          </nav>
          <StockSearch key={pathname} />
        </div>
      </header>
      <main className="wrap">
        <Outlet />
      </main>
      <footer className="wrap">
        <div className="foot">
          <p>출처: 금융위원회(공공데이터포털). 투자 권유가 아니며 데이터가 지연되거나 틀릴 수 있습니다.</p>
        </div>
      </footer>
      <Toast />
    </>
  )
}
