package io.github.softcatch.marketleaders.common;

import java.io.IOException;
import java.net.http.HttpResponse.BodySubscriber;
import java.nio.ByteBuffer;
import java.util.List;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Flow;

/** 외부 API의 본문을 모으다가 상한을 넘으면 연결을 끊는다. Content-Length를 믿지 않고 받은 바이트를 센다. */
public class LimitedBody<T> implements BodySubscriber<T> {

    private final BodySubscriber<T> body;
    private final long maxBytes;
    private Flow.Subscription subscription;
    private long received;

    public LimitedBody(BodySubscriber<T> body, long maxBytes) {
        this.body = body;
        this.maxBytes = maxBytes;
    }

    @Override
    public CompletionStage<T> getBody() {
        return body.getBody();
    }

    @Override
    public void onSubscribe(Flow.Subscription subscription) {
        this.subscription = subscription;
        body.onSubscribe(subscription);
    }

    @Override
    public void onNext(List<ByteBuffer> buffers) {
        received += buffers.stream().mapToLong(ByteBuffer::remaining).sum();
        if (received <= maxBytes) {
            body.onNext(buffers);
        } else {
            body.onError(new TooLargeException()); // 끊어서 생기는 오류보다 먼저 알린다.
            subscription.cancel();
        }
    }

    @Override
    public void onError(Throwable error) {
        body.onError(error);
    }

    @Override
    public void onComplete() {
        body.onComplete();
    }

    public static class TooLargeException extends IOException {
    }
}
