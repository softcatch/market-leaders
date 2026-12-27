package io.github.softcatch.marketleaders.collector.domain;

/** 응답은 왔지만 빠졌거나 읽을 수 없다. 그 날짜를 완료로 표시하면 안 된다. */
public class IncompleteDataException extends RuntimeException {

    public IncompleteDataException(String message) {
        super(message);
    }
}
