package io.github.softcatch.marketleaders.collector.domain;

import java.time.OffsetDateTime;
import java.util.List;

/** 예약 실행 한 번의 기록. 되돌려지지 않게 트랜잭션 밖에서 부른다. */
public interface BatchAttemptStore {

    /** @return 이 예약 시각의 행을 먼저 넣었는지. false면 다른 앱이 실행한다 */
    boolean start(OffsetDateTime scheduledAt);

    /** 다른 앱이 이 실행을 꺼진 것으로 잘못 바꿨어도 덮어쓴다. failure가 null이면 성공이다. */
    void finish(OffsetDateTime scheduledAt, OffsetDateTime finishedAt, String failure);

    /**
     * before보다 앞의 끝나지 않은 실행을 실패로 바꾼다.
     *
     * @return 바꾼 실행마다 저장한 실패 이유
     */
    List<String> failAbandoned(OffsetDateTime before, OffsetDateTime finishedAt);
}
