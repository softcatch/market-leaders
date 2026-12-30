import { redirect, type RouteObject } from 'react-router'
import { LeadersPage } from '../features/leaders/LeadersPage.tsx'
import { StockDetailPage } from '../features/stock/StockDetailPage.tsx'
import { StockListPage } from '../features/stock/StockListPage.tsx'
import { WatchlistPage } from '../features/stock/WatchlistPage.tsx'
import { Layout } from './Layout.tsx'

// 산업군을 보류하는 동안 산업군 주소는 주도주 화면으로 보낸다. 화면 코드는 features/sector/에 남아 있다
const toLeaders = ({ request }: { request: Request }) => redirect(`/${new URL(request.url).search}`)

export const routes: RouteObject[] = [
  {
    Component: Layout,
    children: [
      { path: '/', Component: LeadersPage },
      { path: '/stocks', Component: StockListPage },
      { path: '/watchlist', Component: WatchlistPage },
      { path: '/stocks/:code', Component: StockDetailPage },
      { path: '/sectors', loader: toLeaders },
      { path: '/sectors/:id', loader: toLeaders },
    ],
  },
]
