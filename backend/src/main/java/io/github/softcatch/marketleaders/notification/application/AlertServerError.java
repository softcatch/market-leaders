package io.github.softcatch.marketleaders.notification.application;

import io.github.softcatch.marketleaders.common.ServerErrorOccurred;
import jakarta.annotation.PreDestroy;
import java.time.Duration;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

/** 서버 오류를 10분에 1건만 운영자에게 알린다. 앱마다 따로 세고, 앱을 다시 켜면 건수가 사라진다. */
@Service
class AlertServerError {

    private static final Duration INTERVAL = Duration.ofMinutes(10);
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    private final NotifyOperator operator;
    // 10분에 1건만 맡기고 전송은 5초 안에 끝나므로 작업이 쌓이지 않는다.
    private final ExecutorService sender = Executors.newVirtualThreadPerTaskExecutor();
    private ZonedDateTime lastAlert;
    private int unsent;

    AlertServerError(NotifyOperator operator) {
        this.operator = operator;
    }

    /** 응답이 슬랙을 기다리지 않게 전송만 다른 스레드에 맡긴다. */
    @EventListener
    void on(ServerErrorOccurred error) {
        int skipped;
        synchronized (this) {
            if (lastAlert != null && error.at().isBefore(lastAlert.plus(INTERVAL))) {
                unsent++;
                return;
            }
            lastAlert = error.at();
            skipped = unsent;
            unsent = 0;
        }
        String text = "서버 오류: " + error.at().format(TIME)
                + (error.endpoint() == null ? "" : ", " + error.endpoint())
                + ", " + error.exception()
                + (skipped == 0 ? "" : ". 지난 알림 뒤 보내지 않은 오류 " + skipped + "건");
        sender.execute(() -> operator.send(text));
    }

    /** 앱이 꺼질 때 보내던 알림을 마저 보낸다. */
    @PreDestroy
    void close() {
        sender.close();
    }
}
