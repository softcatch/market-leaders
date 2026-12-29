package io.github.softcatch.marketleaders.collector.api;

import io.github.softcatch.marketleaders.collector.application.BackfillIndicators;
import io.github.softcatch.marketleaders.indicator.application.IndicatorItem;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * 지난 날짜 채우기 명령. 예외가 나면 앱이 0이 아닌 종료 코드로 끝난다.
 *
 * <p>인자가 없으면 상태만 보여주고, --from과 --to를 넣으면 채우고, --items까지 넣으면 이미 채운 날짜를 다시 계산한다.
 */
@Component
@Profile("backfill")
class BackfillCommand implements ApplicationRunner {

    private static final String ALL = "ALL";

    private final BackfillIndicators backfill;

    BackfillCommand(BackfillIndicators backfill) {
        this.backfill = backfill;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (args.containsOption("from") || args.containsOption("to") || args.containsOption("items")) {
            LocalDate from = CollectCommand.date(args, "from");
            LocalDate to = CollectCommand.date(args, "to");
            if (from.isAfter(to)) {
                throw new IllegalArgumentException("시작일 ≤ 종료일이어야 한다: " + from + "~" + to);
            }
            if (args.containsOption("items")) {
                backfill.recalculate(from, to, items(args.getOptionValues("items")));
            } else {
                backfill.run(from, to);
            }
        }
        backfill.report();
    }

    private static Set<IndicatorItem> items(List<String> values) {
        if (values.equals(List.of(ALL))) {
            return EnumSet.allOf(IndicatorItem.class);
        }
        try {
            if (values.size() == 1) {
                return Arrays.stream(values.getFirst().split(",", -1)).map(IndicatorItem::valueOf)
                        .collect(Collectors.toSet());
            }
        } catch (IllegalArgumentException e) {
            // 아래에서 쓸 수 있는 값을 알린다.
        }
        throw new IllegalArgumentException("--items에는 " + ALL + "이나 " + Arrays.toString(IndicatorItem.values())
                + " 가운데 고른 것을 쉼표로 이어 한 번 넣는다: " + values);
    }
}
