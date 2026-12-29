package io.github.softcatch.marketleaders.collector.application;

import io.github.softcatch.marketleaders.collector.domain.TradingDateStore;
import io.github.softcatch.marketleaders.common.ApiException;
import io.github.softcatch.marketleaders.common.ErrorCode;
import io.github.softcatch.marketleaders.common.RequestValues;
import java.time.LocalDate;
import java.util.List;
import org.springframework.stereotype.Service;

/** 조회 API의 기준 날짜를 정한다. 공개된 날짜가 하나도 없으면 모두 DATE-002다. */
@Service
public class FindTradingDates {

    private final TradingDateStore dates;

    FindTradingDates(TradingDateStore dates) {
        this.dates = dates;
    }

    /** 요청의 date를 실제로 쓸 날짜로 바꾼다. 생략(null)하면 공개된 최근 날짜, 휴장일이면 바로 앞 거래일이다. */
    public LocalDate resolve(String date) {
        if (date == null) {
            return latest();
        }
        LocalDate requested = RequestValues.date(date);
        List<LocalDate> published = all();
        if (requested.isBefore(published.getFirst())) {
            throw new ApiException(ErrorCode.DATE_001);
        }
        LocalDate tradingDate = dates.findTradingDateUntil(requested);
        if (requested.isAfter(published.getLast()) && !requested.equals(tradingDate)) {
            throw new ApiException(ErrorCode.DATE_001);
        }
        // 계산이 끝나지 않은 거래일을 앞 날짜로 답하면 화면이 휴장일로 안내한다.
        if (!published.contains(tradingDate)) {
            throw new ApiException(ErrorCode.DATE_002);
        }
        return tradingDate;
    }

    /** 공개된 최근 날짜. */
    public LocalDate latest() {
        return all().getLast();
    }

    /** 공개된 날짜 전부. 오래된 순서다. */
    public List<LocalDate> all() {
        List<LocalDate> published = dates.findPublished();
        if (published.isEmpty()) {
            throw new ApiException(ErrorCode.DATE_002);
        }
        return published;
    }
}
