package io.github.softcatch.marketleaders.stock.domain;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** 검색어 규칙은 여기서만 확인한다. 문서의 예로 나온 종목명 말고는 모두 지어냈다. */
class StockSearchTest {

    private static final String CODE = "000010";

    @ParameterizedTest
    @CsvSource({
        // 초성만, 글자와 초성 섞기, 이름의 중간, 합쳐진 자음
        "ㅅㅅㅈㅈ, 삼성전자", "삼성ㅈㅈ, 삼성전자", "성전, 삼성전자", "ㄳ, 가사",
        // 받침을 치기 전의 마지막 글자
        "삼서, 삼성전자",
        // 받침 그대로와 다음 글자의 첫소리
        "깅, 깅스", "깅, 기아", "값, 값진", "값, 갑시다", "갔, 갔다", "갔, 가쓰리",
        // 공백과 대소문자는 검색어와 이름 양쪽에서 무시한다
        "' 가 짜sK ', 가짜Sk", "가짜sk, 가 짜SK",
        // 기호는 그 글자가 있는 이름만 찾는다
        "나.(, 가나.(주)"
    })
    void 이름을_찾는다(String query, String name) {
        assertThat(new StockSearch(query).matches(CODE, name)).isTrue();
    }

    @ParameterizedTest
    @CsvSource({
        // 받침을 느슨하게 보는 것은 마지막 글자뿐이다
        "사성, 삼성전자", "깅스, 기아스",
        // 겹받침은 뒤 자음까지 맞아야 하고 ㅆ은 ㅅ으로 나누지 않는다
        "값, 갑자기", "갔, 가수", "깅, 기차"
    })
    void 규칙에_맞지_않는_이름은_찾지_않는다(String query, String name) {
        assertThat(new StockSearch(query).matches(CODE, name)).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"%", "_", ".", "*", "(", "[", "\\"})
    void 기호는_일반_글자라_모든_종목과_맞지_않는다(String query) {
        assertThat(new StockSearch(query).matches(CODE, "가짜전자")).isFalse();
    }

    @ParameterizedTest
    @CsvSource({"0a1, true", "'00 A1b', true", "0a2, false"})
    void 종목코드는_대소문자_구분_없이_일부만_맞아도_찾는다(String query, boolean expected) {
        assertThat(new StockSearch(query).matches("00A1B0", "가짜전자")).isEqualTo(expected);
    }

    /** 0은 이름이 검색어로 시작하고 받침까지 그대로, 1은 시작하지만 받침을 넘김, 2는 그 밖이다. */
    @ParameterizedTest
    @CsvSource({
        "깅, 깅스, 0", "깅, 기아, 1", "깅, 대깅, 2", "깅, 대기아, 2",
        "값, 값진, 0", "값, 갑시다, 1",
        "ㅅㅅ, 삼성전자, 0", "삼서, 삼성전자, 0", "' s k', S K가짜, 0",
        // 종목코드로만 맞은 종목
        "0000, 가짜전자, 2"
    })
    void 이름의_앞부분과_받침이_맞는_정도로_순위를_준다(String query, String name, int expected) {
        assertThat(new StockSearch(query).rank(name)).isEqualTo(expected);
    }
}
