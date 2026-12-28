package io.github.softcatch.marketleaders.notification.application;

import io.github.softcatch.marketleaders.notification.domain.OperatorChannel;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

@Service
public class NotifyOperator {

    private static final Logger log = LoggerFactory.getLogger(NotifyOperator.class);

    private final OperatorChannel channel;

    NotifyOperator(OperatorChannel channel) {
        this.channel = channel;
    }

    /** 실패해도 예외를 던지지 않는다. 알림 때문에 배치가 실패하면 안 된다. */
    public void send(String text) {
        try {
            channel.post(text);
        } catch (RuntimeException e) {
            log.warn("운영자 알림을 보내지 못했다: {}", e.getMessage());
        }
    }
}
