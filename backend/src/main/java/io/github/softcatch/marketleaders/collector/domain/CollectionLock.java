package io.github.softcatch.marketleaders.collector.domain;

/** 수집을 한 번에 하나만 실행하게 하는 잠금. */
public interface CollectionLock {

    /** 기다리지 않는다. 이미 잡혀 있으면 {@link CollectionAlreadyRunningException}을 던진다. */
    Held acquire();

    interface Held extends AutoCloseable {

        /** 저장하기 직전마다 부른다. 잠금을 잃었으면 {@link CollectionLockLostException}을 던진다. */
        void verify();

        /** 예외를 던지지 않는다. 저장이 끝난 수집을 실패로 만들거나 원래 예외를 가리지 않는다. */
        @Override
        void close();
    }
}
