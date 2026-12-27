package io.github.softcatch.marketleaders.stock.application;

import io.github.softcatch.marketleaders.stock.domain.Stock;
import io.github.softcatch.marketleaders.stock.domain.StockStore;
import io.github.softcatch.marketleaders.stock.domain.StockType;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/** 하루치 상장종목 목록을 종류를 구분해 저장한다. 부르는 쪽의 트랜잭션에 들어간다. */
@Service
public class SaveListedStocks {

    private static final Logger log = LoggerFactory.getLogger(SaveListedStocks.class);

    private final StockStore stocks;

    SaveListedStocks(StockStore stocks) {
        this.stocks = stocks;
    }

    /** @param market KOSPI 또는 KOSDAQ */
    public record Listing(String code, String isin, String name, String market, String corporationName) {
    }

    public void save(LocalDate listedOn, List<Listing> listings) {
        Set<String> known = stocks.findListedCodes();
        List<String> suspects = listings.stream()
                .filter(l -> !known.contains(l.code()) && StockType.mayBeNewFund(l.code(), l.corporationName()))
                .map(Listing::code).toList();

        stocks.saveAll(listings.stream().map(l -> new Stock(l.code(), l.isin(), l.name(), l.market(),
                StockType.classify(l.code(), l.corporationName()), listedOn)).toList());

        if (!suspects.isEmpty()) {
            log.warn("펀드인지 확인할 새 종목: {}", suspects);
        }
    }
}
