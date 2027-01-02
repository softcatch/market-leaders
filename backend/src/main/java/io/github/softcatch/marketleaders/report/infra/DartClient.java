package io.github.softcatch.marketleaders.report.infra;

import static java.time.format.DateTimeFormatter.BASIC_ISO_DATE;

import io.github.softcatch.marketleaders.common.ApiException;
import io.github.softcatch.marketleaders.common.ErrorCode;
import io.github.softcatch.marketleaders.common.LimitedBody;
import io.github.softcatch.marketleaders.report.domain.Report;
import io.github.softcatch.marketleaders.report.domain.ReportSource;
import io.github.softcatch.marketleaders.report.domain.Section;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodySubscribers;
import java.nio.charset.StandardCharsets;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 금융감독원 OpenDART.
 *
 * <p>요청 주소에 인증키가 들어 있고 오류 본문이 주소를 되돌려 보낼 수 있다. 그래서 주소, 본문, 예외 메시지를 로그와 예외에 넣지 않는다.
 */
@Component
class DartClient implements ReportSource {

    private static final Logger log = LoggerFactory.getLogger(DartClient.class);
    /** 가장 큰 응답은 회사 번호 전체로 약 4MB다. */
    private static final long MAX_BODY_BYTES = 16L << 20;
    /** 이 날짜부터 접수된 보고서를 받는다. */
    private static final String FIRST_RECEIVED_ON = "20150101";
    /** 한 쪽은 100건이다. 2015년부터 모두 받아도 한 회사가 100건이 안 된다. */
    private static final int MAX_PAGES = 20;
    private static final Pattern ERROR_STATUS = Pattern.compile("<status>(\\d{3})</status>");
    private static final Pattern REPORT_NAME = Pattern.compile("(사업|반기|분기)보고서\\s*\\((\\d{4})\\.(\\d{2})\\)");

    private final String baseUrl;
    private final String key;
    private final Duration timeout;
    private final HttpClient http = HttpClient.newHttpClient();
    private final JsonMapper json = new JsonMapper();

    /** @param timeout 요청 하나의 본문까지 다 받는 시간 제한 */
    DartClient(@Value("${market-leaders.dart.base-url}") String baseUrl, @Value("${DART_API_KEY:}") String key,
            @Value("${market-leaders.dart.timeout}") Duration timeout) {
        this.baseUrl = baseUrl;
        this.key = key;
        this.timeout = timeout;
    }

    @Override
    public Map<String, String> fetchCorpCodes(long deadline) {
        String label = "회사 번호";
        byte[] body = get(label, "corpCode.xml", "", deadline);
        if (!DartDocument.isZip(body)) {
            throw unavailable(label, "응답 코드 " + errorStatus(body));
        }
        XMLInputFactory factory = XMLInputFactory.newDefaultFactory();
        factory.setProperty(XMLInputFactory.SUPPORT_DTD, false);
        factory.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
        Map<String, String> corpCodes = new HashMap<>();
        try (var zip = new DartDocument.LimitedZip(body)) {
            if (zip.getNextEntry() != null) {
                XMLStreamReader xml = factory.createXMLStreamReader(zip);
                String corpCode = "";
                while (xml.hasNext()) {
                    if (xml.next() != XMLStreamConstants.START_ELEMENT) {
                        continue;
                    }
                    if (xml.getLocalName().equals("corp_code")) {
                        corpCode = xml.getElementText().strip();
                    } else if (xml.getLocalName().equals("stock_code")) {
                        String stockCode = xml.getElementText().strip(); // 상장하지 않은 회사는 비어 있다.
                        if (!stockCode.isEmpty() && corpCode.matches("[0-9]{8}")) {
                            corpCodes.put(stockCode, corpCode);
                        }
                    }
                }
            }
        } catch (IOException | XMLStreamException | IllegalArgumentException e) {
            throw unavailable(label, "읽을 수 없다 " + e.getClass().getSimpleName());
        }
        if (corpCodes.isEmpty()) {
            throw unavailable(label, "상장회사가 없다");
        }
        return corpCodes;
    }

    @Override
    public List<Report> fetchReports(String corpCode, LocalDate until, long deadline) {
        String label = "목록 " + corpCode;
        List<Report> reports = new ArrayList<>();
        int pages = 1;
        for (int page = 1; page <= pages; page++) {
            byte[] body = get(label, "list.json", "&corp_code=" + corpCode + "&bgn_de=" + FIRST_RECEIVED_ON + "&end_de="
                    + until.format(BASIC_ISO_DATE) + "&pblntf_ty=A&last_reprt_at=N&page_count=100&page_no=" + page,
                    deadline);
            try {
                JsonNode root = json.readTree(body);
                String status = root.path("status").asString("");
                if (status.equals("013") && page == 1) { // 접수된 보고서가 없다.
                    return List.of();
                }
                if (!status.equals("000")) {
                    throw unavailable(label, "응답 코드 " + (status.matches("\\d{3}") ? status : "모름"));
                }
                for (JsonNode item : root.required("list")) {
                    Matcher name = REPORT_NAME.matcher(item.required("report_nm").asString());
                    if (name.find()) { // 결산서류처럼 다른 정기공시는 뺀다.
                        reports.add(report(corpCode, item, name));
                    }
                }
                pages = root.required("total_page").asInt();
            } catch (JacksonException | DateTimeException e) {
                throw unavailable(label, "읽을 수 없다 " + e.getClass().getSimpleName());
            }
            if (pages > MAX_PAGES) {
                throw unavailable(label, "쪽이 너무 많다");
            }
        }
        return reports;
    }

    private Report report(String corpCode, JsonNode item, Matcher name) {
        String receiptNo = item.required("rcept_no").asString();
        if (!receiptNo.matches("[0-9]{14}")) {
            throw unavailable("목록 " + corpCode, "접수번호가 14자리가 아니다");
        }
        Report.Type type = switch (name.group(1)) {
            case "사업" -> Report.Type.ANNUAL;
            case "반기" -> Report.Type.HALF;
            default -> Report.Type.QUARTER;
        };
        LocalDate period = LocalDate.of(Integer.parseInt(name.group(2)), Integer.parseInt(name.group(3)), 1);
        return new Report(receiptNo, corpCode, type, period, item.required("report_nm").asString().strip(),
                LocalDate.parse(item.required("rcept_dt").asString(), BASIC_ISO_DATE), null);
    }

    @Override
    public List<Section> fetchSections(String receiptNo, long deadline) {
        String label = "본문 " + receiptNo;
        byte[] body = get(label, "document.xml", "&rcept_no=" + receiptNo, deadline);
        if (!DartDocument.isZip(body)) {
            String status = errorStatus(body);
            if (status.equals("014")) {
                return noBody(receiptNo, "원본이 없다");
            }
            throw unavailable(label, "응답 코드 " + status);
        }
        try {
            String chapter = DartDocument.businessChapter(body);
            if (chapter == null) {
                return noBody(receiptNo, "ZIP에 본문 파일이 없다");
            }
            return chapter.isEmpty() ? noBody(receiptNo, "\"사업의 내용\" 제목이 없다") : DartDocument.sections(chapter);
        } catch (IOException | IllegalArgumentException e) {
            throw unavailable(label, "읽을 수 없다 " + e.getClass().getSimpleName());
        }
    }

    /** 본문이 없다고 저장하면 다시 받지 않으므로 이유를 남긴다. */
    private static List<Section> noBody(String receiptNo, String reason) {
        log.warn("DART 본문이 없는 것으로 저장한다. 접수번호 {}: {}", receiptNo, reason);
        return List.of();
    }

    private byte[] get(String label, String api, String query, long deadline) {
        if (key.isBlank()) {
            throw unavailable(label, "인증키가 없다. 환경 변수 DART_API_KEY를 넣는다");
        }
        long wait = Math.min(timeout.toNanos(), deadline - System.nanoTime());
        if (wait <= 0) {
            throw unavailable(label, "전체 시간 초과");
        }
        HttpRequest request;
        try {
            request = HttpRequest.newBuilder(URI.create(baseUrl + "/api/" + api + "?crtfc_key="
                    + URLEncoder.encode(key, StandardCharsets.UTF_8) + query)).build();
        } catch (IllegalArgumentException e) { // 메시지에 주소가 들어 있다.
            throw unavailable(label, "주소 형식이 틀렸다. market-leaders.dart.base-url을 확인한다");
        }
        var future = http.sendAsync(request,
                info -> new LimitedBody<>(BodySubscribers.ofByteArray(), MAX_BODY_BYTES));
        try {
            // HttpRequest.timeout은 본문이 멈춘 경우를 막지 못하므로 본문까지 받는 시간을 여기서 잰다.
            HttpResponse<byte[]> response = future.get(wait, TimeUnit.NANOSECONDS);
            if (response.statusCode() != 200) {
                throw unavailable(label, "HTTP " + response.statusCode());
            }
            return response.body();
        } catch (TimeoutException e) {
            throw unavailable(label, "시간 초과");
        } catch (ExecutionException e) {
            throw unavailable(label, "연결 오류 " + e.getCause().getClass().getSimpleName());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw unavailable(label, "중단됐다");
        } finally {
            future.cancel(true); // 시간 초과나 중단이면 연결을 끊는다. 끝난 요청에는 영향이 없다.
        }
    }

    /** 오류는 ZIP이 아니라 XML로 온다. 세 자리 숫자가 아니면 서버가 보낸 값을 남기지 않는다. */
    private static String errorStatus(byte[] body) {
        Matcher status = ERROR_STATUS.matcher(new String(body, 0, Math.min(body.length, 1000), StandardCharsets.UTF_8));
        return status.find() ? status.group(1) : "모름";
    }

    /** reason에는 서버가 보낸 글자나 주소를 넣지 않는다. */
    private static ApiException unavailable(String label, String reason) {
        log.warn("DART에서 받지 못했다. {}: {}", label, reason);
        return new ApiException(ErrorCode.REPORT_002);
    }
}
