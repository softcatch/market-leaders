package io.github.softcatch.marketleaders.sector.domain;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 산업군 분류표.
 *
 * @param categories 산업군별 대분류
 * @param sectors 종목코드별 산업군
 * @param undecided 확인했지만 산업군이 미정인 종목코드
 */
public record SectorTable(Map<String, String> categories, Map<String, String> sectors, Set<String> undecided) {

    private static final String HEADER = "종목코드,대분류,산업군";

    /** 이름을 고치거나 빈 값을 채우지 않는다. 형식이 틀리면 줄 번호와 함께 알린다. */
    public static SectorTable parse(String csv) {
        List<String> lines = csv.lines().toList();
        if (lines.isEmpty() || !lines.getFirst().equals(HEADER)) {
            throw new IllegalArgumentException("분류표의 첫 줄은 " + HEADER + "여야 한다");
        }
        Map<String, String> categories = new LinkedHashMap<>();
        Map<String, String> sectors = new LinkedHashMap<>();
        Set<String> undecided = new LinkedHashSet<>();
        for (int i = 1; i < lines.size(); i++) {
            String line = lines.get(i);
            String[] columns = line.split(",", -1);
            check(columns.length == 3, "열이 세 개가 아니다", i, line);
            String code = columns[0];
            String category = columns[1];
            String sector = columns[2];
            check(code.matches("[0-9A-Z]{6}"), "종목코드가 6자리가 아니다", i, line);
            check(category.equals(category.strip()) && sector.equals(sector.strip()), "이름 앞뒤에 공백이 있다", i, line);
            check(!sectors.containsKey(code) && !undecided.contains(code), "같은 종목이 두 줄이다", i, line);
            if (sector.isEmpty()) {
                undecided.add(code);
                continue;
            }
            check(!category.isEmpty(), "산업군은 있는데 대분류가 비었다", i, line);
            String other = categories.putIfAbsent(sector, category);
            check(other == null || other.equals(category), "같은 산업군이 두 대분류에 있다", i, line);
            sectors.put(code, sector);
        }
        if (sectors.isEmpty()) {
            throw new IllegalArgumentException("분류표에 산업군이 있는 종목이 없다");
        }
        return new SectorTable(categories, sectors, undecided);
    }

    /** 미정인 종목도 넣은 모든 종목코드. */
    public Set<String> codes() {
        Set<String> codes = new LinkedHashSet<>(sectors.keySet());
        codes.addAll(undecided);
        return codes;
    }

    private static void check(boolean valid, String problem, int index, String line) {
        if (!valid) {
            throw new IllegalArgumentException("분류표 " + (index + 1) + "번째 줄: " + problem + ": " + line);
        }
    }
}
