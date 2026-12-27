package io.github.softcatch.allowed.price.infra;

import io.github.softcatch.allowed.common.api.CommonResponse;
import io.github.softcatch.allowed.price.domain.PriceDomain;
import org.springframework.stereotype.Component;

@Component
class PriceInfra implements PriceDomain {

    @Override
    public CommonResponse common() {
        return null;
    }
}
