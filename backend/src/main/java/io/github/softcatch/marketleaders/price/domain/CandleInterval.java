package io.github.softcatch.marketleaders.price.domain;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;

/** 봉 하나로 묶는 기간. */
public enum CandleInterval {
    DAY, WEEK, MONTH, YEAR;

    /** 그날이 들어가는 기간의 첫날. 같은 봉이면 값이 같다. 주는 월요일부터 시작한다. */
    LocalDate startOf(LocalDate date) {
        return switch (this) {
            case DAY -> date;
            case WEEK -> date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
            case MONTH -> date.withDayOfMonth(1);
            case YEAR -> date.withDayOfYear(1);
        };
    }
}
