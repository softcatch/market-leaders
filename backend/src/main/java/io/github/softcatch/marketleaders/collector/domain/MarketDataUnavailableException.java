package io.github.softcatch.marketleaders.collector.domain;

/** 출처를 쓸 수 없다. 다른 날짜도 실패할 것이므로 수집을 멈춘다. */
public class MarketDataUnavailableException extends RuntimeException {

    public MarketDataUnavailableException(String message) {
        super(message);
    }
}
