package io.github.softcatch.marketleaders.report.infra;

import io.github.softcatch.marketleaders.report.domain.Section;
import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Reader;
import java.io.SequenceInputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipException;
import java.util.zip.ZipInputStream;
import org.springframework.web.util.HtmlUtils;

/**
 * DART 원본 ZIP에서 "II. 사업의 내용"만 꺼내 소제목별로 나누고 안전한 HTML로 바꾼다.
 *
 * <p>원본에는 이스케이프하지 않은 &amp;와 꺾쇠가 섞여 있어 XML 파서로 읽을 수 없다. 그래서 태그를 직접 찾는다.
 */
final class DartDocument {

    /** 푼 크기의 합. 확인한 원본 88개 중 가장 큰 것이 32MB다. */
    private static final long MAX_UNZIPPED_BYTES = 100L << 20;
    /** "사업의 내용"의 글자 수. 확인한 것 중 가장 큰 것이 2MB다. 넘으면 힙을 지키려고 받지 않는다. */
    private static final int MAX_CHAPTER_CHARS = 4 << 20;
    /** 정리한 제목과 HTML의 글자 수의 합. 확인한 것 중 가장 큰 것이 55만 자다. */
    private static final int MAX_HTML_CHARS = 2 << 20;
    /** 확인한 것 중 가장 많은 것이 13개다. */
    private static final int MAX_SECTIONS = 200;
    /** 사업, 반기, 분기보고서의 본문. 감사보고서 같은 첨부는 번호가 다르다. */
    private static final Pattern BODY = Pattern.compile("<DOCUMENT-NAME\\s+ACODE=\"110\\d\\d\"");
    private static final Pattern BUSINESS = Pattern.compile("(?:II|Ⅱ)\\s*\\.?\\s*사업의\\s*내용.*", Pattern.DOTALL);

    /** 속성값의 꺾쇠까지 태그로 본다. 아는 이름이 아니면 {@code <당기>}처럼 글로 남긴다. */
    private static final Pattern TAG = Pattern.compile("<(/?)([A-Z][A-Z0-9-]*+)"
            + "((?:\\s++[\\w:.-]++\\s*+=\\s*+(?:\"[^\"]{0,2000}+\"|'[^']{0,2000}+'))*+)\\s*+/?>");
    private static final Pattern COLSPAN = Pattern.compile("\\sCOLSPAN\\s*=\\s*[\"'](\\d{1,3})[\"']");
    private static final Pattern ROWSPAN = Pattern.compile("\\sROWSPAN\\s*=\\s*[\"'](\\d{1,3})[\"']");
    private static final Map<String, String> HTML_TAGS = Map.ofEntries(Map.entry("P", "p"), Map.entry("TITLE", "p"),
            Map.entry("TABLE", "table"), Map.entry("THEAD", "thead"), Map.entry("TBODY", "tbody"),
            Map.entry("TR", "tr"), Map.entry("TH", "th"), Map.entry("TD", "td"), Map.entry("TE", "td"),
            Map.entry("TU", "td"));
    /** 태그만 버리고 안의 글은 남긴다. */
    private static final Set<String> DROPPED_TAGS = Set.of("SECTION-1", "SECTION-2", "SECTION-3", "SECTION-4",
            "LIBRARY", "LIBRARYLIST", "INSERTION", "COMMENT", "FILENAME", "SPAN", "A", "TABLE-GROUP", "COLGROUP", "COL",
            "PGBRK", "IMAGE", "IMG", "IMG-CAPTION");
    /** 작성 도구가 넣은 안내. 안의 글까지 버린다. */
    private static final Pattern TOOL_TEXT = element("COMMENT|LIBRARYLIST|FILENAME");
    private static final Pattern IMAGE = element("IMAGE");
    private static final Pattern CAPTION = element("IMG-CAPTION");
    /** PostgreSQL이나 JSON에 넣을 수 없는 글자. 숫자로 적은 엔티티에서 나올 수 있다. */
    private static final Pattern UNSTORABLE = Pattern.compile("[\\p{Cc}\\p{Cs}&&[^\\t\\n\\r]]");

    private DartDocument() {
    }

    /** 2번 그룹이 태그 안의 글이다. 같은 이름의 태그가 또 나오면 멈추므로 글 길이에 비례한 시간에 끝난다. */
    private static Pattern element(String names) {
        return Pattern.compile("<(" + names + ")\\b[^<>]*+>((?:(?!</?\\1\\b).)*+)</\\1>", Pattern.DOTALL);
    }

    static boolean isZip(byte[] body) {
        return body.length > 2 && body[0] == 'P' && body[1] == 'K';
    }

    /** @return 본문 파일이 없으면 null, 본문에 "사업의 내용"이 없으면 빈 문자열 */
    static String businessChapter(byte[] zip) throws IOException {
        try {
            return businessChapter(zip, StandardCharsets.UTF_8.newDecoder());
        } catch (CharacterCodingException e) { // 선언은 utf-8이어도 예전 원본은 CP949다.
            return businessChapter(zip, Charset.forName("MS949").newDecoder()
                    .onMalformedInput(CodingErrorAction.REPLACE).onUnmappableCharacter(CodingErrorAction.REPLACE));
        }
    }

    private static String businessChapter(byte[] zip, CharsetDecoder decoder) throws IOException {
        try (var in = new LimitedZip(zip)) {
            int entries = 0;
            while (in.getNextEntry() != null) {
                entries++;
                byte[] head = in.readNBytes(4000);
                if (BODY.matcher(new String(head, StandardCharsets.ISO_8859_1)).find()) {
                    return businessChapter(new BufferedReader(new InputStreamReader(
                            new SequenceInputStream(new ByteArrayInputStream(head), in), decoder)));
                }
            }
            // 비었거나 잘린 ZIP을 본문이 없는 것으로 저장하지 않게, 끝에 적힌 파일 수와 맞는지 본다.
            ByteBuffer bytes = ByteBuffer.wrap(zip).order(ByteOrder.LITTLE_ENDIAN);
            int end = zip.length - 22;
            while (end >= 0 && bytes.getInt(end) != 0x06054b50) {
                end--;
            }
            if (entries == 0 || end < 0 || (bytes.getShort(end + 10) & 0xffff) != entries) {
                throw new ZipException();
            }
            return null;
        }
    }

    /** 본문은 32MB까지 있어 통째로 올리지 않고 꺾쇠 단위로 읽는다. 압축의 검사합을 확인하도록 끝까지 읽는다. */
    private static String businessChapter(Reader in) throws IOException {
        String business = "";
        StringBuilder text = new StringBuilder(); // 장 밖에서는 꺾쇠 하나까지, 장 안에서는 장의 처음부터
        boolean inChapter = false;
        boolean titled = false;
        int tokenStart = 0;
        for (int c; (c = in.read()) >= 0; ) {
            text.append((char) c);
            if (text.length() > MAX_CHAPTER_CHARS) {
                throw new IOException();
            }
            if (c != '>') {
                continue;
            }
            int chapterStart = text.indexOf("<SECTION-1", tokenStart);
            if (chapterStart >= 0) {
                text.delete(0, chapterStart);
                inChapter = true;
                titled = false;
            } else if (inChapter && !titled && text.indexOf("</TITLE>", tokenStart) >= 0) {
                titled = true;
                inChapter = business.isEmpty() && BUSINESS.matcher(Titled.of(text.toString()).title).matches();
            } else if (inChapter && text.indexOf("</SECTION-1>", tokenStart) >= 0) {
                business = titled ? text.toString() : business;
                inChapter = false;
            }
            if (!inChapter) {
                text.setLength(0);
            }
            tokenStart = text.length();
        }
        return business;
    }

    /** 소제목 태그가 없는 예전 양식은 한 조각이다. 첫 소제목 앞에 글이 있으면 머리글 조각으로 둔다. */
    static List<Section> sections(String chapter) throws IOException {
        String[] parts = Titled.of(chapter).rest.split("(?=<SECTION-2\\b)");
        if (parts.length > MAX_SECTIONS) {
            throw new IOException();
        }
        int chars = 0;
        List<Section> sections = new ArrayList<>();
        for (String part : parts) {
            boolean subtitled = part.startsWith("<SECTION-2");
            Titled titled = subtitled ? Titled.of(part)
                    : new Titled(parts.length == 1 ? "사업의 내용" : "머리글", part);
            String html = html(titled.rest);
            chars += titled.title.length() + html.length();
            if (chars > MAX_HTML_CHARS) {
                throw new IOException();
            }
            if (subtitled || parts.length == 1 || !plain(part).isEmpty()) {
                sections.add(new Section(sections.size() + 1, titled.title, html));
            }
        }
        return sections;
    }

    /** 맨 앞의 제목과 나머지. 제목보다 글이 먼저 나오면 제목이 없는 것으로 본다. */
    private record Titled(String title, String rest) {

        static Titled of(String text) {
            int end = text.indexOf("</TITLE>");
            int start = text.lastIndexOf("<TITLE", end);
            if (end < 0 || start < 0 || !plain(text.substring(0, start)).isEmpty()) {
                return new Titled("제목 없음", text);
            }
            return new Titled(plain(text.substring(start, end)), text.substring(end + "</TITLE>".length()));
        }
    }

    /** 태그를 뺀 한 줄의 글. */
    private static String plain(String text) {
        return HtmlUtils.htmlUnescape(html(text).replaceAll("<[^>]*>", " "))
                .replaceAll("[\\s\\u00a0]+", " ").strip();
    }

    /** 허용한 태그만 새로 쓰고, 나머지는 모두 이스케이프한 글이다. 원본의 속성은 칸 병합의 숫자만 옮긴다. */
    private static String html(String text) {
        text = TOOL_TEXT.matcher(text).replaceAll("");
        text = IMAGE.matcher(text).replaceAll(image -> Matcher.quoteReplacement("<P>그림: " + imageName(image.group(2))
                + "(원문에서 보기)</P>"));
        StringBuilder html = new StringBuilder();
        Matcher tag = TAG.matcher(text);
        int from = 0;
        while (tag.find()) {
            String name = HTML_TAGS.get(tag.group(2));
            if (name == null && !DROPPED_TAGS.contains(tag.group(2))) {
                continue;
            }
            html.append(escape(text.substring(from, tag.start())));
            from = tag.end();
            if (name != null) {
                html.append('<').append(tag.group(1)).append(name);
                if (tag.group(1).isEmpty() && (name.equals("td") || name.equals("th"))) {
                    appendSpan(html, "colspan", COLSPAN.matcher(tag.group(3)));
                    appendSpan(html, "rowspan", ROWSPAN.matcher(tag.group(3)));
                }
                html.append('>');
            }
        }
        return html.append(escape(text.substring(from))).toString();
    }

    private static void appendSpan(StringBuilder html, String name, Matcher span) {
        if (span.find() && Integer.parseInt(span.group(1)) > 1) {
            html.append(' ').append(name).append("=\"").append(Integer.parseInt(span.group(1))).append('"');
        }
    }

    /** 설명이 없으면 파일 이름. 결과는 다시 이스케이프를 거친다. */
    private static String imageName(String image) {
        Matcher caption = CAPTION.matcher(image);
        String name = caption.find() ? caption.group(2).strip() : "";
        return name.isEmpty() ? image : name;
    }

    /** 이미 이스케이프된 글과 아닌 글이 섞여 있어 먼저 푼다. &amp;cr;은 DART의 줄바꿈이다. */
    private static String escape(String text) {
        String plain = UNSTORABLE.matcher(HtmlUtils.htmlUnescape(text)).replaceAll("");
        return HtmlUtils.htmlEscape(plain, "UTF-8").replace("&amp;cr;", "<br>");
    }

    /** 푼 크기가 상한을 넘으면 멈춘다. 건너뛰는 파일도 센다. 파일 이름은 쓰지 않으므로 깨져 있어도 읽는다. */
    static final class LimitedZip extends ZipInputStream {

        private long unzipped;

        LimitedZip(byte[] zip) {
            super(new ByteArrayInputStream(zip), StandardCharsets.ISO_8859_1);
        }

        @Override
        public int read(byte[] buffer, int offset, int length) throws IOException {
            int count = super.read(buffer, offset, length);
            unzipped += Math.max(count, 0);
            if (unzipped > MAX_UNZIPPED_BYTES) {
                throw new ZipException();
            }
            return count;
        }
    }
}
