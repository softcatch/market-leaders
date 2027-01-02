package io.github.softcatch.marketleaders;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.slf4j.LoggerFactory;

/** 내 PC 안에서만 뜨는 가짜 DART. 회사, 접수번호, 글은 모두 지어냈고 태그 모양만 실제와 같다. */
class FakeDart implements AutoCloseable {

    static final String KEY = "notARealDartKey";

    /** 오류 본문은 요청 주소를 인증키까지 되돌려 보낸다. STALLED는 절반만 보내고 연결을 붙잡는다. */
    enum Mode { NORMAL, HTTP_500, LIMIT_020, TRUNCATED, STALLED, EMPTY_ZIP }

    record Request(String path, Map<String, String> query) {
    }

    private record Filing(String corpCode, String name, String receiptNo) {

        /** 정정 표시를 뺀 이름. 같은 기간의 접수본은 이 이름이 같다. */
        String period() {
            return name.replaceFirst("^(\\[[^]]*])*", "");
        }

        String receivedOn() {
            return receiptNo.substring(0, 8);
        }
    }

    final List<Request> requests = new CopyOnWriteArrayList<>();
    volatile Mode mode = Mode.NORMAL;
    volatile long delayMillis;
    private final List<Filing> filings = new CopyOnWriteArrayList<>();
    private final Map<String, byte[]> documents = new ConcurrentHashMap<>();
    private final ExecutorService executor = Executors.newCachedThreadPool();
    private final HttpServer server;

    FakeDart() throws IOException {
        // 가짜 서버가 받은 주소를 스스로 DEBUG로 남긴다. 앱의 로그만 검사하도록 끈다.
        ((Logger) LoggerFactory.getLogger("com.sun.net.httpserver")).setLevel(Level.OFF);
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.setExecutor(executor);
        server.createContext("/", exchange -> {
            try (exchange) {
                answer(exchange);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        server.start();
    }

    String url() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @Override
    public void close() {
        server.stop(0);
        executor.shutdownNow();
    }

    /** 종목코드의 회사 번호. */
    static String corpCode(String stockCode) {
        return "99" + stockCode;
    }

    void file(String stockCode, String name, String receiptNo) {
        filings.add(new Filing(corpCode(stockCode), name, receiptNo));
    }

    /** 올리지 않은 접수번호는 014로 답한다. */
    void document(String receiptNo, byte[] zip) {
        documents.put(receiptNo, zip);
    }

    private void answer(HttpExchange exchange) throws IOException, InterruptedException {
        Map<String, String> query = Arrays.stream(exchange.getRequestURI().getRawQuery().split("&"))
                .map(pair -> pair.split("=", 2))
                .collect(Collectors.toMap(pair -> pair[0], pair -> URLDecoder.decode(pair[1], StandardCharsets.UTF_8)));
        String path = exchange.getRequestURI().getPath();
        requests.add(new Request(path, query));
        Thread.sleep(delayMillis);

        String echo = exchange.getRequestURI() + " " + query.get("crtfc_key");
        boolean json = path.endsWith(".json");
        byte[] body = mode == Mode.HTTP_500 ? echo.getBytes(StandardCharsets.UTF_8)
                : mode == Mode.LIMIT_020 ? status(json, "020", "요청 제한을 초과했습니다. " + echo)
                : mode == Mode.EMPTY_ZIP ? zip(Map.of())
                : !KEY.equals(query.get("crtfc_key")) ? status(json, "010", "등록되지 않은 키입니다.")
                : switch (path) {
                    case "/api/corpCode.xml" -> corpCodes();
                    case "/api/list.json" -> list(query);
                    case "/api/document.xml" -> documents.getOrDefault(query.get("rcept_no"),
                            status(false, "014", "파일이 존재하지 않습니다."));
                    default -> status(json, "100", "없는 주소입니다.");
                };
        boolean half = mode == Mode.TRUNCATED || mode == Mode.STALLED;
        exchange.sendResponseHeaders(mode == Mode.HTTP_500 ? 500 : 200,
                mode == Mode.TRUNCATED ? body.length / 2 : body.length);
        exchange.getResponseBody().write(body, 0, half ? body.length / 2 : body.length);
        if (mode == Mode.STALLED) {
            exchange.getResponseBody().flush();
            Thread.sleep(20_000);
        }
    }

    private static byte[] status(boolean json, String status, String message) {
        return (json ? "{\"status\":\"%s\",\"message\":\"%s\"}"
                : "<?xml version=\"1.0\" encoding=\"UTF-8\"?><result><status>%s</status><message>%s</message></result>")
                .formatted(status, message.replace("&", "&amp;")).getBytes(StandardCharsets.UTF_8);
    }

    private static byte[] corpCodes() {
        String item = """
                    <list>
                        <corp_code>%s</corp_code>
                        <corp_name>가짜회사</corp_name>
                        <corp_eng_name>Fake &amp; Co.</corp_eng_name>
                        <stock_code>%s</stock_code>
                        <modify_date>20260101</modify_date>
                    </list>
                """;
        return zip(Map.of("CORPCODE.xml", ("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<result>\n"
                + item.formatted("00000001", " ")
                + IntStream.rangeClosed(1, 99).mapToObj("%05d0"::formatted)
                        .map(code -> item.formatted(corpCode(code), code)).collect(Collectors.joining())
                + "</result>").getBytes(StandardCharsets.UTF_8)));
    }

    /** 실제처럼 시작일이 없으면 마지막 날 하루만, page_count가 없으면 10건만, last_reprt_at=Y면 기간마다 최종본만 준다. */
    private byte[] list(Map<String, String> query) {
        String to = query.getOrDefault("end_de", LocalDate.now().format(DateTimeFormatter.BASIC_ISO_DATE));
        String from = query.getOrDefault("bgn_de", to);
        String kind = switch (query.getOrDefault("pblntf_detail_ty", "")) {
            case "A001" -> "사업보고서";
            case "A002" -> "반기보고서";
            case "A003" -> "분기보고서";
            default -> "";
        };
        List<Filing> found = filings.stream()
                .filter(f -> f.corpCode().equals(query.get("corp_code")) && f.name().contains(kind)
                        && f.receivedOn().compareTo(from) >= 0 && f.receivedOn().compareTo(to) <= 0)
                .filter(f -> !"Y".equals(query.get("last_reprt_at")) || filings.stream().noneMatch(other ->
                        other.corpCode().equals(f.corpCode()) && other.period().equals(f.period())
                                && other.receiptNo().compareTo(f.receiptNo()) > 0))
                .sorted(Comparator.comparing(Filing::receiptNo).reversed()).toList();
        if (found.isEmpty()) {
            return status(true, "013", "조회된 데이타가 없습니다.");
        }
        int page = Integer.parseInt(query.getOrDefault("page_no", "1"));
        int size = Math.min(100, Integer.parseInt(query.getOrDefault("page_count", "10")));
        String items = found.stream().skip((page - 1L) * size).limit(size).map(f -> """
                {"corp_code":"%s","corp_name":"가짜회사","stock_code":"%s","corp_cls":"Y","report_nm":"%s",
                "rcept_no":"%s","flr_nm":"가짜회사","rcept_dt":"%s","rm":""}""".formatted(f.corpCode(),
                f.corpCode().substring(2), f.name(), f.receiptNo(), f.receivedOn())).collect(Collectors.joining(","));
        return """
                {"status":"000","message":"정상","page_no":%d,"page_count":%d,"total_count":%d,"total_page":%d,"list":[%s]}
                """.formatted(page, size, found.size(), (found.size() + size - 1) / size, items)
                .getBytes(StandardCharsets.UTF_8);
    }

    // ---- 원본 만들기

    /** 감사보고서와 본문이 함께 든 원본. 이름이 슬래시로 시작하는 원본도 있다. */
    static byte[] report(String receiptNo, Charset charset, String business) {
        return zip(Map.of("/" + receiptNo + "_00760.xml", xml("00760", "").getBytes(charset),
                "/" + receiptNo + ".xml", xml("11011", business).getBytes(charset)));
    }

    /** 첨부만 고쳐서 본문이 없는 원본. */
    static byte[] auditOnly(String receiptNo) {
        return zip(Map.of(receiptNo + "_00760.xml", xml("00760", "").getBytes(StandardCharsets.UTF_8)));
    }

    /** 압축은 약 1MB이고 풀면 300MB인 원본. 실제 본문은 가장 큰 것이 32MB였다. */
    static byte[] huge(String receiptNo) {
        String[] around = xml("11011", "@").split("@");
        byte[] block = "<P>지어낸 글</P>\n".repeat(50_000).getBytes(StandardCharsets.UTF_8);
        var out = new ByteArrayOutputStream();
        try (var zip = new ZipOutputStream(out)) {
            zip.putNextEntry(new ZipEntry(receiptNo + ".xml"));
            zip.write(around[0].getBytes(StandardCharsets.UTF_8));
            for (long size = 0; size < 300L << 20; size += block.length) {
                zip.write(block);
            }
            zip.write(around[1].getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return out.toByteArray();
    }

    /** business는 "II. 사업의 내용" 제목 바로 뒤에 들어간다. */
    private static String xml(String documentCode, String business) {
        return """
                <?xml version="1.0" encoding="utf-8"?>
                <DOCUMENT xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance" xsi:noNamespaceSchemaLocation="dart4.xsd">

                <DOCUMENT-NAME ACODE="%s">가짜 문서</DOCUMENT-NAME>
                <COMPANY-NAME AREGCIK="99000010">가짜회사</COMPANY-NAME>
                <BODY>
                <SECTION-1 ACLASS="MANDATORY" APARTSOURCE="SOURCE">
                <TITLE ATOC="Y" AASSOCNOTE="D-0-1-0-0">I. 회사의 개요</TITLE>
                <SECTION-2 ACLASS="MANDATORY">
                <TITLE ATOC="Y" AASSOCNOTE="D-0-1-1-0">1. 회사의 개요</TITLE>
                <P>앞 장의 글. II. 사업의 내용을 참고.</P>
                </SECTION-2>
                </SECTION-1>
                <SECTION-1 ACLASS="MANDATORY" APARTSOURCE="SOURCE">
                <TITLE ATOC="Y" AASSOCNOTE="D-0-2-0-0" ENG="II. Business Description" ATOCID="9">II. 사업의 내용</TITLE>
                %s
                </SECTION-1>
                <SECTION-1 ACLASS="MANDATORY" APARTSOURCE="SOURCE">
                <TITLE ATOC="Y" AASSOCNOTE="D-0-3-0-0">III. 재무에 관한 사항</TITLE>
                <P>뒤 장의 글</P>
                </SECTION-1>
                </BODY>
                </DOCUMENT>
                """.formatted(documentCode, business);
    }

    private static byte[] zip(Map<String, byte[]> files) {
        var out = new ByteArrayOutputStream();
        try (var zip = new ZipOutputStream(out)) {
            // 본문보다 첨부가 앞에 온다.
            for (String name : files.keySet().stream().sorted(Comparator.reverseOrder()).toList()) {
                zip.putNextEntry(new ZipEntry(name));
                zip.write(files.get(name));
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return out.toByteArray();
    }
}
