package io.github.softcatch.marketleaders.collector.domain;

/** 수집 중에 잠금을 잃었다. 다른 수집이 시작됐을 수 있으므로 더 저장하면 안 된다. */
public class CollectionLockLostException extends RuntimeException {

    public CollectionLockLostException(String message) {
        super(message);
    }
}
