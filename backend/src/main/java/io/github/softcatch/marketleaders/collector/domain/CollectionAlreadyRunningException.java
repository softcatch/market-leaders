package io.github.softcatch.marketleaders.collector.domain;

/** 다른 수집이 잠금을 쥐고 있다. */
public class CollectionAlreadyRunningException extends RuntimeException {

    public CollectionAlreadyRunningException(String message) {
        super(message);
    }
}
