package io.github.softcatch.marketleaders.price.application;

import io.github.softcatch.marketleaders.price.domain.PriceAdjustmentStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/** 저장된 기준가 변경을 지금 시세와 맞춘다. 부르는 쪽의 트랜잭션에 들어간다. */
@Service
public class RefreshPriceAdjustments {

    private static final Logger log = LoggerFactory.getLogger(RefreshPriceAdjustments.class);

    private final PriceAdjustmentStore adjustments;

    RefreshPriceAdjustments(PriceAdjustmentStore adjustments) {
        this.adjustments = adjustments;
    }

    public void refresh() {
        log.info("기준가 변경 갱신: {}행 바뀜", adjustments.refresh());
    }
}
