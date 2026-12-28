package io.github.softcatch.marketleaders.stock.application;

import static java.util.stream.Collectors.toMap;

import io.github.softcatch.marketleaders.stock.domain.MergerDate;
import io.github.softcatch.marketleaders.stock.domain.StockStore;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;

/** 스팩과 합병한 종목의 합병한 날을 찾는다. 그날을 상장일처럼 보고 앞선 시세는 쓰지 않는다. */
@Service
public class FindMergerDates {

    private final StockStore stocks;

    FindMergerDates(StockStore stocks) {
        this.stocks = stocks;
    }

    /**
     * 이력을 아직 받지 않은 날짜면 오류 없이 마지막으로 아는 이력으로 답하므로,
     * asOf의 STOCK_TYPE_HISTORY 완료 기록이 있을 때만 부른다.
     *
     * @return 종목코드별로 asOf까지(당일 포함)의 가장 최근 합병한 날. 합병이 없는 종목은 없다
     */
    public Map<String, LocalDate> on(List<String> codes, LocalDate asOf) {
        if (codes.isEmpty()) {
            return Map.of();
        }
        return stocks.findMergerDates(codes.toArray(String[]::new), asOf).stream()
                .collect(toMap(MergerDate::code, MergerDate::date));
    }
}
