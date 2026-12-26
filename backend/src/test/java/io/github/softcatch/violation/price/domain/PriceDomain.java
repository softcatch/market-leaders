package io.github.softcatch.violation.price.domain;

import io.github.softcatch.violation.price.api.PriceApi;
import io.github.softcatch.violation.price.application.PriceApplication;
import io.github.softcatch.violation.price.infra.PriceInfra;
import org.springframework.stereotype.Component;

@Component
public class PriceDomain {

    PriceApi api;
    PriceApplication application;
    PriceInfra infra;
}
