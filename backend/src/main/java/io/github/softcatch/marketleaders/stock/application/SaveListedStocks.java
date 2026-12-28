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
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** 하루치 상장종목 목록을 종류를 구분해 저장하고, 종류나 법인명이 바뀐 종목은 이력에 남긴다. 부르는 쪽의 트랜잭션에 들어간다. */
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

    /** date보다 뒤 날짜의 이력이 있으면 date의 목록을 저장하면 안 된다. */
    public boolean hasTypeHistoryAfter(LocalDate date) {
        return stocks.hasTypeHistoryAfter(date);
    }

    /** 날짜 순서대로 부른다. 빈 목록을 넘기면 모든 종목이 UNKNOWN이 된다. */
    public void save(LocalDate listedOn, List<Listing> listings) {
        List<Stock> rows = listings.stream().map(l -> new Stock(l.code(), l.isin(), l.name(), l.market(),
                StockType.classify(l.code(), l.corporationName()), listedOn)).toList();
        Set<String> unchanged = stocks.findFundOrNewerCodes(listedOn);
        List<String> newFunds = rows.stream()
                .filter(stock -> stock.type() == StockType.FUND && !StockType.isListedFund(stock.code()))
                .map(Stock::code).filter(code -> !unchanged.contains(code)).toList();

        stocks.saveAll(rows);
        stocks.saveTypeHistory(listedOn, rows.stream().map(Stock::code).toArray(String[]::new),
                rows.stream().map(stock -> stock.type().name()).toArray(String[]::new),
                listings.stream().map(Listing::corporationName).toArray(String[]::new));

        if (!newFunds.isEmpty()) {
            // 완료 기록까지 저장된 뒤에 알린다. 되돌려지면 남기지 않는다.
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    log.warn("법인명 때문에 펀드로 구분한 새 종목. 일반 회사인지 확인한다: {}", newFunds);
                }
            });
        }
    }
}
