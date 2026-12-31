package io.github.softcatch.marketleaders.price.infra;

import io.github.softcatch.marketleaders.price.domain.CandleInterval;
import java.time.LocalDate;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * 끝난 주봉과 월봉. interval은 WEEK나 MONTH만 받는다. asOf가 들어 있는 기간의 봉은 만들지 않고, 합병은 asOf까지만 반영한다.
 * rebuild로 시작하는 메서드는 만든 결과와 다른 행만 쓰고 결과에 없는 봉은 지운 뒤, 쓰거나 지운 행 수를 돌려준다.
 */
@Mapper
interface PriceBarMapper {

    boolean isEmpty();

    /** 과거 전체를 채운다. 그 interval의 봉이 하나도 없을 때만 부른다. */
    int fill(@Param("interval") CandleInterval interval, @Param("asOf") LocalDate asOf);

    /** date가 들어 있는 기간 하나를 모든 종목에 대해 다시 만든다. 끝나지 않은 기간이면 아무것도 만들지 않는다. */
    int rebuildPeriod(@Param("interval") CandleInterval interval, @Param("date") LocalDate date,
            @Param("asOf") LocalDate asOf);

    /** 종목과 날짜의 짝마다 그날이 들어 있는 봉을 다시 만든다. 두 배열은 같은 순서이고 길이가 같다. */
    int rebuildDays(@Param("interval") CandleInterval interval, @Param("codes") String[] codes,
            @Param("dates") LocalDate[] dates, @Param("asOf") LocalDate asOf);

    /** 종목의 모든 봉을 다시 만든다. */
    int rebuildStocks(@Param("interval") CandleInterval interval, @Param("codes") String[] codes,
            @Param("asOf") LocalDate asOf);

    /** 스팩이었던 적이 있는 종목. 합병일이 바뀌거나 합병이 취소될 수 있는 종목은 모두 여기에 든다. */
    String[] findSpacCodes();

    /** 있어야 할 봉과 저장된 봉을 종목과 기간으로 비교한다. 값은 보지 않는다. */
    Difference countDifference(@Param("interval") CandleInterval interval, @Param("asOf") LocalDate asOf);

    /**
     * @param missing 있어야 하는데 없는 봉
     * @param extra 없어야 하는데 있는 봉
     */
    record Difference(int missing, int extra) {
    }
}
