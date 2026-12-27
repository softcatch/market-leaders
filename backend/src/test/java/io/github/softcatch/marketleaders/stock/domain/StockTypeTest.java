package io.github.softcatch.marketleaders.stock.domain;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** 법인명은 모두 지어냈다. 제외 목록 3개만 실제 종목코드다. */
class StockTypeTest {

    @ParameterizedTest
    @CsvSource({
        // 제외 목록은 법인명과 관계없이 펀드다.
        "088980, 가짜인프라투융자회사, FUND", "088980, 가짜전자 주식회사, FUND", "088980, 가짜부동산투자회사, FUND",
        "415640, 가짜인프라투융자회사, FUND", "415640, 가짜전자 주식회사, FUND", "415640, 가짜부동산투자회사, FUND",
        "094800, 가짜인프라투융자회사, FUND", "094800, 가짜전자 주식회사, FUND", "094800, 가짜부동산투자회사, FUND",
        // 끝자리가 0이 아니면 법인명보다 우선주가 먼저다.
        "000015, 가짜전자 주식회사, PREFERRED", "00002K, 가짜위탁관리부동산투자회사, PREFERRED",
        "000025, 가짜선박투자회사, PREFERRED", "000035, 가짜제1호기업인수목적 주식회사, PREFERRED",
        "000030, 가짜제1호기업인수목적 주식회사, SPAC",
        "000040, 가짜위탁관리부동산투자회사, REIT", "000040, 주식회사 가짜기업구조조정부동산투자회사, REIT",
        "000050, 가짜1호선박투자회사, FUND", "000050, 가짜유전해외자원개발투자회사, FUND",
        "000050, 가짜부동산집합투자회사, FUND", "000050, 가짜기반시설투융자회사, FUND",
        "000010, 가짜전자 주식회사, COMMON", "0004Y0, 가짜전자 주식회사, COMMON",
        "000010, 가짜투자, COMMON", "000010, 주식회사 가짜벤처투자, COMMON", "000010, 가짜투자 주식회사, COMMON"
    })
    void 종목코드와_법인명으로_종류를_구분한다(String code, String corporationName, StockType expected) {
        assertThat(StockType.classify(code, corporationName)).isEqualTo(expected);
    }
}
