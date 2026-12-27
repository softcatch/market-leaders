package io.github.softcatch.violation.stock.api;

import io.github.softcatch.violation.collector.infra.CollectorInfra;
import io.github.softcatch.violation.price.api.PriceApi;
import io.github.softcatch.violation.price.domain.PriceDomain;
import io.github.softcatch.violation.price.infra.PriceInfra;

public class StockApi {

    PriceApi priceApi;
    PriceDomain priceDomain;
    PriceInfra priceInfra;
    CollectorInfra collectorInfra;
}
