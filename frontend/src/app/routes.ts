import type { RouteObject } from 'react-router'
import { LeadersPage } from '../features/leaders/LeadersPage.tsx'
import { SectorDetailPage } from '../features/sector/SectorDetailPage.tsx'
import { SectorListPage } from '../features/sector/SectorListPage.tsx'
import { ScreenerPage } from '../features/stock/ScreenerPage.tsx'
import { StockDetailPage } from '../features/stock/StockDetailPage.tsx'
import { StockListPage } from '../features/stock/StockListPage.tsx'
import { WatchlistPage } from '../features/stock/WatchlistPage.tsx'
import { Layout } from './Layout.tsx'
import { PrivacyPage } from './PrivacyPage.tsx'

export const routes: RouteObject[] = [
  {
    Component: Layout,
    children: [
      { path: '/', Component: LeadersPage },
      { path: '/stocks', Component: StockListPage },
      { path: '/screener', Component: ScreenerPage },
      { path: '/watchlist', Component: WatchlistPage },
      { path: '/stocks/:code', Component: StockDetailPage },
      { path: '/sectors', Component: SectorListPage },
      { path: '/sectors/:id', Component: SectorDetailPage },
      { path: '/privacy', Component: PrivacyPage },
    ],
  },
]
