package io.github.softcatch.marketleaders.collector.infra;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.slf4j.LoggerFactory;

/** 내 PC 안에서만 뜨는 가짜 공공데이터 서버. 응답은 순서대로 쓰고, 마지막 응답은 계속 되풀이한다. */
class FakeDataGoKr implements AutoCloseable {

    interface Reply {
        void send(HttpExchange exchange) throws IOException, InterruptedException;
    }

    record Request(long arrivedAt, String path, String rawQuery) {

        Map<String, String> query() {
            return Arrays.stream(rawQuery.split("&")).map(pair -> pair.split("=", 2))
                    .collect(Collectors.toMap(pair -> pair[0], pair -> URLDecoder.decode(pair[1], StandardCharsets.UTF_8)));
        }
    }

    final List<Request> requests = new CopyOnWriteArrayList<>();
    /** 응답을 다 보내기 전에 클라이언트가 연결을 끊으면 열린다. */
    final CountDownLatch disconnected = new CountDownLatch(1);
    final AtomicInteger maxConcurrent = new AtomicInteger();
    private final AtomicInteger active = new AtomicInteger();
    private final ExecutorService executor = Executors.newCachedThreadPool();
    private final HttpServer server;

    FakeDataGoKr(Reply... replies) throws IOException {
        // 가짜 서버가 받은 주소를 스스로 DEBUG로 남긴다. 클라이언트의 로그만 검사하도록 끈다.
        ((Logger) LoggerFactory.getLogger("com.sun.net.httpserver")).setLevel(Level.OFF);
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.setExecutor(executor);
        AtomicInteger order = new AtomicInteger();
        server.createContext("/", exchange -> {
            long arrivedAt = System.nanoTime();
            maxConcurrent.accumulateAndGet(active.incrementAndGet(), Math::max);
            URI uri = exchange.getRequestURI();
            requests.add(new Request(arrivedAt, uri.getPath(), uri.getRawQuery()));
            try {
                replies[Math.min(order.getAndIncrement(), replies.length - 1)].send(exchange);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (IOException e) {
                disconnected.countDown();
            } finally {
                active.decrementAndGet();
                exchange.close();
            }
        });
        server.start();
    }

    URI url() {
        return URI.create("http://127.0.0.1:" + server.getAddress().getPort());
    }

    /** 이웃한 두 요청이 도착한 시각의 차이(밀리초). */
    List<Long> gapsMillis() {
        return IntStream.range(1, requests.size())
                .mapToObj(i -> (requests.get(i).arrivedAt() - requests.get(i - 1).arrivedAt()) / 1_000_000).toList();
    }

    @Override
    public void close() {
        server.stop(0);
        executor.shutdownNow();
    }

    static Reply status(int status, String body) {
        return exchange -> {
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, bytes.length);
            exchange.getResponseBody().write(bytes);
        };
    }

    /** body 뒤에 공백을 붙여 bytes만큼 보낸다. withLength면 Content-Length로 길이를 미리 알린다. */
    static Reply padded(int status, boolean withLength, String body, long bytes) {
        return exchange -> {
            byte[] first = body.getBytes(StandardCharsets.UTF_8);
            byte[] spaces = " ".repeat(64 * 1024).getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, withLength ? bytes : 0);
            var out = exchange.getResponseBody();
            out.write(first);
            for (long left = bytes - first.length; left > 0; left -= spaces.length) {
                out.write(spaces, 0, (int) Math.min(left, spaces.length));
            }
        };
    }

    static Reply items(int totalCount, String... items) {
        return status(200, """
                {"response":{"header":{"resultCode":"00","resultMsg":"NORMAL SERVICE."},
                "body":{"numOfRows":5000,"pageNo":1,"totalCount":%d,"items":{"item":[%s]}}}}
                """.formatted(totalCount, String.join(",", items)));
    }

    // 아래 종목과 값은 모두 지어낸 것이다.

    static String index(String series, String closeValue) {
        return """
                {"basDt":"20250131","idxNm":"코스피","idxCsf":"%s","clpr":"%s","vs":".51","fltRt":"-.02"}
                """.formatted(series, closeValue);
    }

    static String listed(String code, String market) {
        return """
                {"basDt":"20250131","srtnCd":"%s","isinCd":"KR7000000000","mrktCtg":"%s","itmsNm":"가짜종목",
                "crno":"0000000000000","corpNm":"가짜종목 주식회사"}
                """.formatted(code, market);
    }

    static String quote(String code, String market, String open, String change, String volume) {
        return """
                {"basDt":"20250131","srtnCd":"%s","isinCd":"KR7000000000","itmsNm":"가짜종목","mrktCtg":"%s",
                "clpr":"1050","vs":"%s","fltRt":".51","mkp":"%s","hipr":"1100","lopr":"990","trqu":"%s",
                "trPrc":"9000000000","lstgStCnt":"3000000000","mrktTotAmt":"3150000000000"}
                """.formatted(code, market, change, open, volume);
    }
}
