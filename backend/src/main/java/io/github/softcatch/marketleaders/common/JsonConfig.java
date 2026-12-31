package io.github.softcatch.marketleaders.common;

import org.springframework.boot.jackson.autoconfigure.JsonMapperBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class JsonConfig {

    /** 숫자 자리의 " "를 null로 읽으면 조건이 말없이 빠지므로 거절한다. application.yaml에는 이 설정이 없다. */
    @Bean
    JsonMapperBuilderCustomizer rejectBlankAsNull() {
        return builder -> builder.withCoercionConfigDefaults(config -> config.setAcceptBlankAsEmpty(false));
    }
}
