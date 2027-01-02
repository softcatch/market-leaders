import { hashKey, useQuery } from '@tanstack/react-query'
import { type SyntheticEvent, useEffect, useRef, useState } from 'react'
import { flushSync } from 'react-dom'
import { useSearchParams } from 'react-router'
import { gtag } from '../../shared/analytics.ts'
import { ApiError, TOO_MANY_REQUESTS } from '../../shared/api/client.ts'
import { screenerQuery, sectorGroupsQuery } from '../../shared/api/queries.ts'
import { DatePicker } from '../../shared/date/DatePicker.tsx'
import { PastNotice } from '../../shared/date/PastNotice.tsx'
import { useAsOf } from '../../shared/date/useAsOf.ts'
import { count } from '../../shared/format.ts'
import { useListParams } from '../../shared/listParams.ts'
import { useMarket } from '../../shared/market.ts'
import { MarketFilter } from '../../shared/MarketFilter.tsx'
import { Pages } from '../../shared/Pages.tsx'
import { LoadError, Loading } from '../../shared/RequestStatus.tsx'
import { STOCK_SORTS } from '../../shared/sortStocks.ts'
import { StockTable } from '../../shared/StockTable.tsx'
import { showToast } from '../../shared/toast.ts'
import { ConditionRow } from './ConditionRow.tsx'
import { SaveForm } from './SaveForm.tsx'
import {
  changeField, type Condition, DEFINITIONS, errorsOf, type Key, KEYS, loadScreens, ma50Notice, parseConditions, periodOf, SAVE_FAILED,
  type SavedScreen, SCREENS_FULL, SCREENS_MAX, saveScreens, toRequest, useScreens, type Values,
} from './screenConditions.ts'
import './screener.css'

const NONE: Condition[] = []

const isSame = (a: readonly Condition[], b: readonly Condition[]) => hashKey([toRequest(a)]) === hashKey([toRequest(b)])
const has = (conditions: readonly Condition[], key: Key) => conditions.some(([picked]) => picked === key)
const isValid = (condition: Condition) => errorsOf(condition).length === 0

// 표의 숫자가 조건을 만족한 날의 값과 다를 수 있는 조건
const differsFromTable = ([key, { interval = 'day', within, average = '20' }]: Condition) =>
  ['volume', 'change', 'rs', 'gap'].includes(key) && (Number(within) > 1 || interval !== 'day' || average !== '20')

export function ScreenerPage() {
  const root = useRef<HTMLDivElement>(null)
  const { date, ready } = useAsOf()
  const [market] = useMarket()
  const { sortOf, page: askedPage, set, setSort, clearPage } = useListParams()
  const sort = sortOf(STOCK_SORTS)
  const q = useSearchParams()[0].get('q')

  // 고치는 중인 조건. 아직 고치지 않았으면 주소의 조건을 보여준다
  const [draft, setDraft] = useState<Condition[]>()
  const [flagged, setFlagged] = useState<Key[]>([])
  // 뒤로 가기나 메뉴로 주소의 조건이 바뀌면 고치던 조건을 버린다. 검색을 눌러 바뀐 것이면 둘이 같다
  const [seenQ, setSeenQ] = useState(q)
  if (q !== seenQ) {
    setSeenQ(q)
    if (draft && JSON.stringify(draft) !== q) setDraft(undefined)
  }

  const askedNotice = ma50Notice(q)
  useEffect(() => {
    if (askedNotice) showToast(askedNotice)
  }, [askedNotice])

  const asked = parseConditions(q)
  const askedSector = asked?.find(([key]) => key === 'sector')?.[1].id
  const groups = useQuery({ ...sectorGroupsQuery(), enabled: has(draft ?? asked ?? NONE, 'sector') })
  // 목록을 받지 못했으면 번호의 형식만 확인한다
  const isUnknown = (sector: string) =>
    groups.data !== undefined && !groups.data.some(({ sectors }) => sectors.some(({ id }) => id === Number(sector)))
  const unknownSector = askedSector !== undefined && isUnknown(askedSector)
  // 마지막으로 검색한 조건. 검색한 적이 없거나 주소의 조건이 틀렸으면 undefined다
  const searched = unknownSector ? undefined : asked
  // 저장된 조건에 목록에서 없어진 산업군이 있으면 고르지 않은 것으로 본다
  const picked = (draft ?? searched ?? NONE).map((condition): Condition =>
    condition[0] === 'sector' && isUnknown(condition[1].id) ? ['sector', DEFINITIONS.sector.initial] : condition,
  )

  const screens = useScreens()
  const [saving, setSaving] = useState(false)
  // 저장할 조건이 없어지면 저장 칸을 닫는다
  if (saving && picked.length === 0) setSaving(false)

  // 시장은 주소에 없다. 바뀌면 주소에서 쪽 번호가 빠지기 전에도 1쪽으로 보아, 새 시장의 이전 쪽을 부르지 않는다
  const [seenMarket, setSeenMarket] = useState(market)
  const marketChanged = market !== seenMarket
  if (marketChanged && askedPage === 1) setSeenMarket(market)
  const page = marketChanged ? 1 : askedPage

  const queryOf = (conditions: readonly Condition[], pageNumber: number) =>
    screenerQuery({ ...toRequest(conditions), market, date, sort: sort.key, dir: sort.dir, page: pageNumber })
  const current = queryOf(searched ?? NONE, page)
  const { data, error, isError, isPlaceholderData, refetch } = useQuery({
    ...current,
    enabled: ready && searched !== undefined && (askedSector === undefined || groups.isFetched),
    // 정렬과 쪽만 바꿨을 때 이전 표를 남긴다. 마지막 쪽을 넘어 비어 있던 결과는 남기지 않는다
    placeholderData: (previous, query) => {
      const before = query && { ...(query.queryKey[1] as Record<string, unknown>), sort: sort.key, dir: sort.dir, page }
      const same = before && hashKey([before]) === hashKey([current.queryKey[1]])
      return same && previous?.data.stocks.length ? previous : undefined
    },
  })
  const result = searched && data

  const beyondLast = page > 1 && !isPlaceholderData && result?.data.stocks.length === 0
  const dropPage = askedPage > 1 && (marketChanged || beyondLast)
  useEffect(() => {
    if (dropPage) clearPage()
  })

  const goToPage = (next: number) => {
    set({ page: next })
    window.scrollTo(0, 0)
    // 마지막 쪽에서는 "다음"이 비활성이 되어 초점을 잃는다
    document.querySelector('main')?.focus({ preventScroll: true })
  }

  const focusOn = (selector: string) => root.current?.querySelector<HTMLElement>(selector)?.focus()
  const focusChip = (key: Key) => focusOn(`[data-chip=${key}]`)

  // 고친 조건은 틀린 칸이 없어질 때까지만 알린다
  const update = (next: Condition[], flag = flagged) => {
    setDraft(next)
    setFlagged(flag.filter((key) => next.some((condition) => condition[0] === key && !isValid(condition))))
  }
  const remove = (key: Key) => update(picked.filter(([other]) => other !== key))
  const toggle = (key: Key) =>
    has(picked, key) ? remove(key) : update([...picked, [key, DEFINITIONS[key].initial]])

  // 담은 조건을 통째로 바꾼다. 취소하면 바꾸기 전으로 되돌리고 검색은 하지 않는다
  const replaceAll = (next: Condition[], message: string, notice = '') => {
    update(next, [])
    if (picked.length === 0 || isSame(picked, next)) return notice && showToast(notice)
    showToast(`${message} ${notice}`.trim(), () => {
      flushSync(() => update(picked, []))
      focusOn('[data-clear]')
    })
  }

  const openScreen = ({ conds }: SavedScreen) => {
    const text = JSON.stringify(conds)
    replaceAll(parseConditions(text) ?? NONE, '고른 조건을 바꿨습니다.', ma50Notice(text))
  }

  const removeScreen = (screen: SavedScreen) => {
    // 다른 탭에서 바꾼 것을 지우지 않도록 저장된 값을 다시 읽는다
    const before = loadScreens()
    const others = (list: SavedScreen[]) => list.filter(({ name }) => name !== screen.name)
    saveScreens(others(before))
    focusChip(KEYS[0])
    showToast('내 조건을 삭제했습니다.', () => {
      const now = loadScreens()
      if (others(now).length < now.length) return
      // 그 사이 다른 탭에서 저장해 가득 찼으면, 되돌릴 때 맨 뒤 조건이 잘려 나간다
      if (now.length >= SCREENS_MAX) return showToast(SCREENS_FULL)
      const index = before.findIndex(({ name }) => name === screen.name)
      if (!saveScreens(now.toSpliced(index, 0, screen))) showToast(SAVE_FAILED)
    })
  }

  const change = (key: Key, before: Values, field: string, value: string) => {
    const { values, notice } = changeField(key, before, field, value)
    update(
      picked.map((condition) => (condition[0] === key ? [key, values] : condition)),
      field === 'interval' ? [...flagged, key] : flagged,
    )
    if (!notice) return
    const fields = Object.keys(values).filter((name) => values[name] !== before[name])
    showToast(notice, () => {
      // 그 사이 조건을 빼거나 이 값들을 바꿨으면 그대로 둔다
      setDraft((now) =>
        now?.map((condition) =>
          condition[0] === key && fields.every((name) => condition[1][name] === values[name])
            ? [key, { ...condition[1], ...Object.fromEntries(fields.map((name) => [name, before[name]])) }]
            : condition,
        ),
      )
      if (!isValid([key, before])) setFlagged((now) => [...now, key])
      focusOn(`[data-key=${key}] select`)
    })
  }

  // 틀린 값이 있으면 알리고 그 칸으로 초점을 옮긴다
  const check = () => {
    const wrong = picked.filter((condition) => !isValid(condition)).map(([key]) => key)
    if (wrong.length === 0) return true
    flushSync(() => setFlagged(wrong))
    focusOn('[aria-invalid=true]')
    return false
  }

  const search = (event: SyntheticEvent) => {
    event.preventDefault()
    if (!check()) return
    gtag('event', 'screener_search', { conditions: picked.map(([key]) => key).toSorted().join('+') || 'none' })
    for (const [condition, values] of picked) {
      // 비울 수 있는 칸은 횟수와 넘은 지이고, 비운 것은 1과 같다
      const detail = Object.entries(values).map(([field, value]) => `${field}=${value || 1}`)
      gtag('event', 'screener_condition', { condition, detail: detail.join(',') })
    }
    set({ q: JSON.stringify(picked) })
    // 같은 요청이면 주소를 바꿔도 다시 보내지 않으므로, 실패했을 때만 직접 보낸다
    if (searched && isError && hashKey(queryOf(picked, 1).queryKey) === hashKey(current.queryKey)) void refetch()
  }

  const changed = searched !== undefined && (!picked.every(isValid) || !isSame(picked, searched))
  const total = result?.data.totalCount ?? 0

  return (
    <div className="screener" ref={root}>
      <div className="head">
        <h1>조건 검색</h1>
        <DatePicker />
      </div>
      <PastNotice asOf={result?.asOf} />
      <div className="bar">
        <MarketFilter />
      </div>
      <p className="basis">
        <b>일봉, 주봉, 월봉은 조건마다 고릅니다.</b> 기준일은 위에서 고른 날짜이고, 기간은 기준일이 든 봉을 1로 셉니다.
        끝나지 않은 주와 달은 기준일까지의 값으로 계산합니다. 기간 안에 한 번이라도 만족하면 찾고, 조건마다 만족한 날은
        서로 달라도 됩니다. 기간은 일봉 250, 주봉 52, 월봉 12까지 넣을 수 있습니다.
      </p>
      <section className="choose" aria-labelledby="choose-title">
        <h2 id="choose-title">조건 고르기</h2>
        <dl className="pick">
          <dt>미리 만든 조건</dt>
          <dd>
            <button
              type="button"
              onClick={() => replaceAll([['volume', DEFINITIONS.volume.initial]], '고른 조건을 바꿨습니다.')}
            >
              거래량이 터진 양봉
            </button>
          </dd>
          <dt>내 조건</dt>
          <dd>
            <div className="my">
              {screens.map((screen) => (
                <span key={screen.name}>
                  <button type="button" onClick={() => openScreen(screen)}>
                    {screen.name}
                  </button>
                  <button type="button" aria-label={`${screen.name} 삭제`} onClick={() => removeScreen(screen)}>
                    ×
                  </button>
                </span>
              ))}
            </div>
            <small>이 브라우저에만 저장됩니다. 브라우저 데이터를 지우면 사라집니다.</small>
          </dd>
          <dt id="chips-title">조건</dt>
          <dd role="group" aria-labelledby="chips-title">
            {KEYS.map((key) => (
              <button key={key} type="button" data-chip={key} aria-pressed={has(picked, key)} onClick={() => toggle(key)}>
                {DEFINITIONS[key].name}
              </button>
            ))}
          </dd>
        </dl>
      </section>
      <div className="tools">
        <div>
          <h2 id="picked-title">{picked.length > 0 ? `고른 조건 ${picked.length}개` : '고른 조건 없음'}</h2>
          {picked.length > 0 && <small>모두 만족하는 종목을 찾습니다</small>}
        </div>
        <button
          type="button"
          className="btn"
          disabled={picked.length === 0}
          aria-expanded={saving}
          aria-controls="save-form"
          onClick={() => setSaving(!saving)}
        >
          지금 조건 저장
        </button>
        <button
          type="button"
          className="btn"
          data-clear
          disabled={picked.length === 0}
          onClick={() => {
            replaceAll([], '조건을 모두 풀었습니다.')
            focusChip(KEYS[0])
          }}
        >
          조건 모두 풀기
        </button>
      </div>
      {saving && (
        <SaveForm
          conditions={picked}
          check={check}
          onClose={() => {
            setSaving(false)
            focusOn('[aria-controls=save-form]')
          }}
        />
      )}
      <form noValidate onSubmit={search}>
        {picked.length > 0 && (
          <ol className="cond" role="list" aria-labelledby="picked-title">
            {picked.map((condition, i) => (
              <ConditionRow
                key={condition[0]}
                number={i + 1}
                condition={condition}
                showErrors={flagged.includes(condition[0])}
                sectorGroups={groups.data ?? []}
                onChange={(field, value) => change(condition[0], condition[1], field, value)}
                onRemove={() => {
                  remove(condition[0])
                  focusChip(condition[0])
                }}
              />
            ))}
          </ol>
        )}
        {has(picked, 'sector') && groups.isError && (
          <LoadError onRetry={groups.refetch} message="산업군 목록을 불러오지 못했습니다." />
        )}
        <div className="go">
          <button>{picked.length > 0 ? `조건 ${picked.length}개로 검색` : '검색'}</button>
          <span role="status">
            {result && (
              <>
                {searched.length > 0 ? `조건 ${searched.length}개를 모두 만족하는 종목` : '전체 종목'}{' '}
                <b>{count(total)}종목</b>
              </>
            )}
          </span>
        </div>
      </form>
      {result && searched.some(([, { within }]) => within) && (
        <p className="basis">
          <b>찾은 기간</b>{' '}
          {searched
            .filter(([, { within }]) => within)
            .map((condition) => `${DEFINITIONS[condition[0]].name.replace(', ', '·')} ${periodOf(condition)}`)
            .join(', ')}
        </p>
      )}
      <p className="past" role="status" hidden={!changed}>
        {changed && '조건이 바뀌었습니다. 검색을 눌러 주세요. 아래는 바꾸기 전 조건의 결과입니다.'}
      </p>
      {total > 0 && searched?.some(differsFromTable) && (
        <p className="basis">
          표의 숫자는 모두 기준일의 일봉 값이고, 평균 대비 거래량의 평균은 직전 20일입니다. 조건을 만족한 날의 값과 다를 수
          있습니다.
        </p>
      )}
      {!searched ? (
        <div className="none">
          조건을 고르고 검색을 눌러 주세요. 조건 없이 검색하면 전체 종목을 보여줍니다.
        </div>
      ) : result && !beyondLast ? (
        <>
          <StockTable
            stocks={result.data.stocks}
            sort={sort}
            onSort={setSort}
            empty={
              <>
                모든 조건을 만족하는 종목이 없습니다. 조건을 빼거나 값을 바꿔 보세요.
                {searched.some(([, { interval = 'day' }]) => interval !== 'day') && (
                  <>
                    <br />
                    시세는 2020년 1월부터 있어, 지난 날짜에서는 주봉이나 월봉이 모자라 나오지 않을 수 있습니다.
                  </>
                )}
              </>
            }
          />
          <Pages page={page} totalPages={result.data.totalPages} onPage={goToPage} />
        </>
      ) : isError ? (
        <LoadError
          onRetry={refetch}
          message={
            error instanceof ApiError && error.code === TOO_MANY_REQUESTS
              ? '요청이 많아 검색하지 못했습니다. 잠시 뒤 다시 시도해 주세요.'
              : undefined
          }
        />
      ) : (
        <Loading />
      )}
    </div>
  )
}
