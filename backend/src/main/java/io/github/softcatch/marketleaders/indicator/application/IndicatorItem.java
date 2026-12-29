package io.github.softcatch.marketleaders.indicator.application;

/** 골라서 다시 계산할 수 있는 항목. 항목마다 바꾸는 열은 DailyIndicatorMapper.xml의 insertAll에 있다. */
public enum IndicatorItem {
    RS, NEW_HIGH, HIGH_LOW_52W, ABOVE_MA50, VOLUME_RATIO
}
