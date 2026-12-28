package io.github.softcatch.marketleaders.notification.domain;

public interface OperatorChannel {

    /** 보내지 못하면 예외를 던진다. 예외에는 비밀값과 원인 예외를 넣지 않는다. */
    void post(String text);
}
