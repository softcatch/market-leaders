package io.github.softcatch.marketleaders.report.domain;

/**
 * "사업의 내용"을 소제목으로 나눈 조각.
 *
 * @param seq  원문에 나온 순서. 1부터
 * @param html 허용한 태그만 남긴 HTML. 제목은 들어 있지 않다. 제목만 조회하면 null
 */
public record Section(int seq, String title, String html) {
}
