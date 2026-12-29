package io.github.softcatch.marketleaders.stock.domain;

import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/** 검색어 하나로 종목명과 종목코드를 찾는 규칙. 공백과 대소문자는 구분하지 않는다. */
public final class StockSearch {

    private static final String INITIALS = "ㄱㄲㄴㄷㄸㄹㅁㅂㅃㅅㅆㅇㅈㅉㅊㅋㅌㅍㅎ";
    /** 맨 앞의 빈칸은 받침이 없는 글자다. */
    private static final String FINALS = " ㄱㄲㄳㄴㄵㄶㄷㄹㄺㄻㄼㄽㄾㄿㅀㅁㅂㅄㅅㅆㅇㅈㅊㅋㅌㅍㅎ";
    /** 자판에서 합쳐지는 자음. ㄲ과 ㅆ은 한 자음이라 나누지 않는다. */
    private static final Map<String, String> PAIRS = Map.ofEntries(
            Map.entry("ㄳ", "ㄱㅅ"), Map.entry("ㄵ", "ㄴㅈ"), Map.entry("ㄶ", "ㄴㅎ"), Map.entry("ㄺ", "ㄹㄱ"),
            Map.entry("ㄻ", "ㄹㅁ"), Map.entry("ㄼ", "ㄹㅂ"), Map.entry("ㄽ", "ㄹㅅ"), Map.entry("ㄾ", "ㄹㅌ"),
            Map.entry("ㄿ", "ㄹㅍ"), Map.entry("ㅀ", "ㄹㅎ"), Map.entry("ㅄ", "ㅂㅅ"));
    private static final int SYLLABLES_PER_INITIAL = 588;
    /** 전각 공백 같은 유니코드 공백도 지운다. */
    private static final Pattern SPACES = Pattern.compile("\\s+", Pattern.UNICODE_CHARACTER_CLASS);

    private final String query;
    private final Pattern exact;
    private final Pattern moved;

    public StockSearch(String query) {
        this.query = normalize(query);
        this.exact = pattern(this.query);
        this.moved = pattern(moveFinal(this.query));
    }

    /** 공백만 있는 검색어인지. */
    public boolean isEmpty() {
        return query.isEmpty();
    }

    public boolean matches(String code, String name) {
        String target = normalize(name);
        return exact.matcher(target).find() || moved.matcher(target).find() || normalize(code).contains(query);
    }

    /** 작을수록 먼저다. 0은 이름이 검색어로 시작하고 받침까지 그대로, 1은 시작하지만 받침을 다음 글자로 넘김, 2는 그 밖이다. */
    public int rank(String name) {
        String target = normalize(name);
        if (exact.matcher(target).lookingAt()) {
            return 0;
        }
        return moved.matcher(target).lookingAt() ? 1 : 2;
    }

    private static String normalize(String value) {
        return SPACES.matcher(value).replaceAll("").toLowerCase(Locale.ROOT);
    }

    /** 초성은 그 초성의 모든 글자와, 받침 없는 마지막 글자는 받침이 있는 글자와도 맞는다. 반복이 없어 긴 검색어도 느려지지 않는다. */
    private static Pattern pattern(String query) {
        int[] chars = query.codePoints().mapToObj(Character::toString)
                .flatMapToInt(letter -> PAIRS.getOrDefault(letter, letter).codePoints()).toArray();
        StringBuilder regex = new StringBuilder();
        for (int i = 0; i < chars.length; i++) {
            int letter = chars[i];
            int initial = INITIALS.indexOf(letter);
            if (initial >= 0) {
                char first = (char) ('가' + initial * SYLLABLES_PER_INITIAL);
                regex.append('[').appendCodePoint(letter).append(first).append('-')
                        .append((char) (first + SYLLABLES_PER_INITIAL - 1)).append(']');
            } else if (i == chars.length - 1 && isSyllable(letter) && finalOf(letter) == 0) {
                regex.append('[').appendCodePoint(letter).append('-')
                        .append((char) (letter + FINALS.length() - 1)).append(']');
            } else {
                regex.append(Pattern.quote(Character.toString(letter)));
            }
        }
        return Pattern.compile(regex.toString());
    }

    /** 마지막 글자의 받침을 다음 글자의 첫소리로 넘긴다(깅 → 기ㅇ, 값 → 갑ㅅ). 넘길 받침이 없으면 그대로 준다. */
    private static String moveFinal(String query) {
        if (query.isEmpty()) {
            return query;
        }
        char last = query.charAt(query.length() - 1);
        if (!isSyllable(last) || finalOf(last) == 0) {
            return query;
        }
        String consonant = FINALS.substring(finalOf(last), finalOf(last) + 1);
        // 첫 글자는 남는 받침, 둘째 글자는 넘어가는 자음이다.
        String split = PAIRS.getOrDefault(consonant, " " + consonant);
        char stay = (char) (last - finalOf(last) + FINALS.indexOf(split.charAt(0)));
        return query.substring(0, query.length() - 1) + stay + split.charAt(1);
    }

    private static boolean isSyllable(int letter) {
        return letter >= '가' && letter <= '힣';
    }

    private static int finalOf(int syllable) {
        return (syllable - '가') % FINALS.length();
    }
}
