import { Link, NavLink, Outlet } from 'react-router'

export function Layout() {
  return (
    <>
      <header className="top">
        <div className="wrap">
          <Link className="brand" to="/">
            마켓리더스
          </Link>
          <nav className="nav" aria-label="주요 메뉴">
            <NavLink to="/" end>
              주도주
            </NavLink>
            <NavLink to="/stocks">종목</NavLink>
            <NavLink to="/sectors">산업군</NavLink>
            <NavLink to="/watchlist">관심</NavLink>
          </nav>
        </div>
      </header>
      <main className="wrap">
        <Outlet />
      </main>
    </>
  )
}
