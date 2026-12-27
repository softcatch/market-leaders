package io.github.softcatch.allowed.price.api;

import io.github.softcatch.allowed.common.api.CommonResponse;
import io.github.softcatch.allowed.price.application.PriceApplication;
import io.github.softcatch.allowed.price.domain.PriceDomain;
import io.github.softcatch.allowed.stock.application.StockApplication;
import org.springframework.stereotype.Component;

@Component
public class PriceApi {

    PriceApplication application;
    PriceDomain domain;
    StockApplication otherFeature;
    CommonResponse common;
}
