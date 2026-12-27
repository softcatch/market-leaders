package io.github.softcatch.marketleaders.common;

import java.time.Clock;
import java.time.ZoneId;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class ClockConfig {

    /** 서버의 기본 시간대가 GMT여도 오늘 날짜가 밀리지 않게 한국 시간대를 직접 지정한다. */
    @Bean
    Clock clock() {
        return Clock.system(ZoneId.of("Asia/Seoul"));
    }
}
