package io.github.softcatch.marketleaders.collector.domain;

import java.time.LocalDate;
import java.util.List;

/**
 * 시세 출처. 빈 목록은 "자료 없음"이다. 휴장일인지 아직 갱신되지 않았는지는 알 수 없다.
 *
 * <p>응답이 빠졌으면 {@link IncompleteDataException}, 출처를 쓸 수 없으면 {@link MarketDataUnavailableException}을 던진다.
 */
public interface MarketDataClient {

    /** from과 to를 모두 포함한다. 코스피와 코스닥만 된다. */
    List<IndexQuote> fetchIndex(Market market, LocalDate from, LocalDate to);

    List<ListedStock> fetchListedStocks(LocalDate date);

    List<StockQuote> fetchStockQuotes(LocalDate date);

    /** 수집 한 번을 시작할 때 부른다. 한 번에 보내는 요청 수를 제한하는 출처는 여기서부터 다시 센다. */
    default void startRun() {
    }
}
