package io.github.softcatch.marketleaders.stock.domain;

import java.time.LocalDate;

/** 스팩이 합병해 스팩이 아닌 종류로 바뀐 날. */
public record MergerDate(String code, LocalDate date) {
}
