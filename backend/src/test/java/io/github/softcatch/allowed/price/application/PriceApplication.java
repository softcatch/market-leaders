package io.github.softcatch.allowed.price.application;

import io.github.softcatch.allowed.common.api.CommonResponse;
import io.github.softcatch.allowed.price.domain.PriceDomain;
import io.github.softcatch.allowed.stock.application.StockApplication;
import org.springframework.stereotype.Component;

@Component
public class PriceApplication {

    PriceDomain domain;
    StockApplication otherFeature;
    CommonResponse common;
}
