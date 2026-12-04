package com.flowgo.tools;

import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;

import javax.crypto.SecretKey;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.LongAdder;

/**
 * 抢单链路压测客户端（自研，不依赖 JMeter）。
 *
 * <h3>为什么自己写而不直接用 JMeter</h3>
 * 抢单压测的难点不在「发请求」，在两件更容易搞错的事：
 * <ol>
 *   <li><b>失败分类</b>：800 人抢 50 单，750 次「已被抢」是预期结果，不是错误。
 *       JMeter 的失败率会把它们全算成错误，压测报告直接失真。</li>
 *   <li><b>身份隔离</b>：并发上限是<b>按坐席</b>算的。800 个线程共用一个 token
 *       等于 800 人抢同一个人的 5 个名额——测的是单坐席争抢，不是多坐席并发。</li>
 * </ol>
 * 所以这里为每个线程签一个独立坐席的 token，且按业务码分类统计。
 *
 * <h3>用法</h3>
 * <pre>
 * # 前置：灌工单与坐席（scripts/seed-tickets.sql、scripts/seed-agents.sql）
 * java -cp target/classes com.flowgo.tools.GrabLoadTest \
 *      --base=http://127.0.0.1:8081 \
 *      --secret=local-dev-only-secret-at-least-32-bytes-long-0001 \
 *      --agents=800 --duration=60 --min-id=1 --max-id=5000
 * </pre>
 */
public final class GrabLoadTest {

    private static final LongAdder SUCCESS = new LongAdder();
    private static final LongAdder ALREADY_TAKEN = new LongAdder();
    private static final LongAdder OVER_LIMIT = new LongAdder();
    private static final LongAdder NOT_READY = new LongAdder();
    private static final LongAdder OTHER_BIZ = new LongAdder();
    private static final LongAdder NET_ERROR = new LongAdder();
    private static final Map<String, LongAdder> BIZ_CODES = new ConcurrentHashMap<>();
    private static final AtomicLong MAX_LATENCY_US = new AtomicLong();
    private static final LongAdder TOTAL_LATENCY_US = new LongAdder();
    private static final LongAdder REQUEST_COUNT = new LongAdder();
    private static final List<Long> LATENCIES_MS = java.util.Collections.synchronizedList(new ArrayList<>());

    /** 压测坐席在数据库里的起始 id（scripts/seed-agents.sql 用 1001）。 */
    private static final long AGENT_BASE_ID = 1001L;

    public static void main(String[] args) throws Exception {
        Map<String, String> opt = parse(args);
        String base = opt.getOrDefault("base", "http://127.0.0.1:8081");
        String secret = opt.getOrDefault("secret", "local-dev-only-secret-at-least-32-bytes-long-0001");
        int agents = Integer.parseInt(opt.getOrDefault("agents", "800"));
        int durationSec = Integer.parseInt(opt.getOrDefault("duration", "60"));
        long minId = Long.parseLong(opt.getOrDefault("min-id", "1"));
        long maxId = Long.parseLong(opt.getOrDefault("max-id", "5000"));

        SecretKey key = Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8));
        List<String> tokens = new ArrayList<>(agents);
        for (int i = 0; i < agents; i++) {
            tokens.add(mint(key, AGENT_BASE_ID + i));
        }

        System.out.printf("压测参数: base=%s agents=%d duration=%ds tickets=[%d,%d]%n",
                base, agents, durationSec, minId, maxId);
        System.out.println("说明: 每个线程使用独立坐席 token（并发上限按坐席计算，共用 token 会测错对象）");

        HttpClient http = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(3))
                .executor(Executors.newFixedThreadPool(64))
                .build();

        warmup(http, base, tokens.get(0), minId);
        System.out.println("预热完成，开始正式压测...");

        CountDownLatch gate = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(agents);
        // 用自定义线程工厂而不是默认的：默认池线程是「非 daemon」没错，
        // 但 main 里 HttpClient 自带一个 64 线程池，两者混在一起时
        // JVM 退出条件不清晰，实测会卡在 System.exit 之前。显式给线程起名 +
        // 结束时 shutdownNow，退出才可控。
        ExecutorService pool = Executors.newFixedThreadPool(agents, r -> {
            Thread t = new Thread(r, "loadtest-agent");
            t.setDaemon(false);
            return t;
        });
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(durationSec);

        for (int i = 0; i < agents; i++) {
            final int seq = i;
            final String token = tokens.get(i);
            pool.submit(() -> {
                try {
                    gate.await();
                    while (System.nanoTime() < deadline) {
                        long ticketId = minId + (long) (Math.random() * (maxId - minId + 1));
                        grab(http, base, token, ticketId, seq);
                    }
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                } finally {
                    done.countDown();
                }
            });
        }

        long start = System.nanoTime();
        gate.countDown();
        done.await(durationSec + 60L, TimeUnit.SECONDS);
        long elapsedMs = Math.max(1, (System.nanoTime() - start) / 1_000_000);
        pool.shutdownNow();

        report(elapsedMs);
        // HttpClient 的内部线程池是非 daemon 的，不显式退出进程会挂住。
        System.out.flush();
        System.exit(0);
    }

    /** 签一个坐席 token，claims 与 JwtUtil.issue 完全一致（uid / dept / perms）。 */
    private static String mint(SecretKey key, long userId) {
        Instant now = Instant.now();
        return Jwts.builder()
                .subject(String.valueOf(userId))
                .claim("uid", userId)
                .claim("dept", 2L)
                .claim("perms", List.of("ticket:grab", "ticket:list"))
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plusSeconds(7200)))
                .signWith(key)
                .compact();
    }

    private static void warmup(HttpClient http, String base, String token, long minId) {
        for (int i = 0; i < 20; i++) {
            try {
                send(http, base, token, minId + i, "warm-" + i);
            } catch (Exception ignored) {
                // 预热失败不影响正式压测
            }
        }
        REQUEST_COUNT.reset();
        TOTAL_LATENCY_US.reset();
        MAX_LATENCY_US.set(0);
        LATENCIES_MS.clear();
        SUCCESS.reset(); ALREADY_TAKEN.reset(); OVER_LIMIT.reset();
        NOT_READY.reset(); OTHER_BIZ.reset(); NET_ERROR.reset();
        BIZ_CODES.clear();
    }

    private static void grab(HttpClient http, String base, String token, long ticketId, int seq) {
        // 每次请求独立 X-Request-Id：同一个 id 的重复请求会被幂等层直接挡掉，
        // 那样测到的是幂等快路径的 QPS，不是抢单链路的 QPS。
        String requestId = "lt-" + seq + "-" + System.nanoTime();
        long t0 = System.nanoTime();
        try {
            String body = send(http, base, token, ticketId, requestId);
            long costUs = (System.nanoTime() - t0) / 1000;
            REQUEST_COUNT.increment();
            TOTAL_LATENCY_US.add(costUs);
            MAX_LATENCY_US.accumulateAndGet(costUs, Math::max);
            LATENCIES_MS.add(costUs / 1000);
            classify(body);
        } catch (Exception ex) {
            NET_ERROR.increment();
        }
    }

    private static String send(HttpClient http, String base, String token, long ticketId, String requestId)
            throws Exception {
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create(base + "/api/v1/tickets/" + ticketId + "/grab"))
                .timeout(Duration.ofSeconds(5))
                .header("Authorization", "Bearer " + token)
                .header("X-Request-Id", requestId)
                .POST(HttpRequest.BodyPublishers.noBody())
                .build();
        HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString());
        return resp.body();
    }

    /**
     * 按业务码分类。2005（已被抢）在压测里是**正常结果**，不是失败：
     * 800 人抢 50 单，本来就该有 750 次被挡。
     */
    private static void classify(String body) {
        String code = extractCode(body);
        BIZ_CODES.computeIfAbsent(code, k -> new LongAdder()).increment();
        switch (code) {
            case "0" -> SUCCESS.increment();
            case "2005" -> ALREADY_TAKEN.increment();
            case "2006" -> OVER_LIMIT.increment();
            case "2007" -> NOT_READY.increment();
            default -> OTHER_BIZ.increment();
        }
    }

    private static String extractCode(String json) {
        if (json == null) {
            return "null";
        }
        int idx = json.indexOf("code");
        if (idx < 0) {
            return "unparsable";
        }
        int colon = json.indexOf(':', idx);
        if (colon < 0) {
            return "unparsable";
        }
        int end = colon + 1;
        while (end < json.length() && Character.isWhitespace(json.charAt(end))) {
            end++;
        }
        int numEnd = end;
        while (numEnd < json.length()
                && (Character.isDigit(json.charAt(numEnd)) || json.charAt(numEnd) == '-')) {
            numEnd++;
        }
        return numEnd > end ? json.substring(end, numEnd) : "unparsable";
    }

    private static void report(long elapsedMs) {
        long total = REQUEST_COUNT.sum();
        long success = SUCCESS.sum();
        double qps = total * 1000.0 / elapsedMs;
        double avgMs = total > 0 ? TOTAL_LATENCY_US.sum() / 1000.0 / total : 0;
        double maxMs = MAX_LATENCY_US.get() / 1000.0;

        List<Long> sorted;
        synchronized (LATENCIES_MS) {
            sorted = new ArrayList<>(LATENCIES_MS);
        }
        java.util.Collections.sort(sorted);
        long p50 = percentile(sorted, 50);
        long p95 = percentile(sorted, 95);
        long p99 = percentile(sorted, 99);

        System.out.println();
        System.out.println("================ 压测结果 ================");
        System.out.printf("时长          : %.1f s%n", elapsedMs / 1000.0);
        System.out.printf("总请求        : %d%n", total);
        System.out.printf("实测 QPS      : %.0f%n", qps);
        System.out.printf("成功抢到      : %d%n", success);
        System.out.printf("已被抢(2005)  : %d   <- 正常结果，不算失败%n", ALREADY_TAKEN.sum());
        System.out.printf("超并发上限    : %d%n", OVER_LIMIT.sum());
        System.out.printf("坐席未就绪    : %d%n", NOT_READY.sum());
        System.out.printf("其它业务码    : %d%n", OTHER_BIZ.sum());
        System.out.printf("网络/超时错误 : %d%n", NET_ERROR.sum());
        System.out.printf("耗时 P50/P95/P99/MAX : %d / %d / %d / %.0f ms%n", p50, p95, p99, maxMs);
        System.out.println("--- 业务码分布 ---");
        List<String> keys = new ArrayList<>(BIZ_CODES.keySet());
        keys.sort(String::compareTo);
        for (String k : keys) {
            System.out.printf("  code=%-8s %d%n", k, BIZ_CODES.get(k).sum());
        }
        System.out.println("=========================================");
        System.out.println("超抢校验 SQL（结果必须为 0 行）：");
        System.out.println("  SELECT ticket_id, COUNT(*) FROM ticket_grab_record");
        System.out.println("  WHERE result=1 GROUP BY ticket_id HAVING COUNT(*) > 1;");
    }

    private static long percentile(List<Long> sorted, int p) {
        if (sorted.isEmpty()) {
            return 0;
        }
        int idx = (int) Math.ceil(sorted.size() * p / 100.0) - 1;
        idx = Math.max(0, Math.min(sorted.size() - 1, idx));
        return sorted.get(idx);
    }

    private static Map<String, String> parse(String[] args) {
        Map<String, String> map = new HashMap<>();
        for (String a : args) {
            if (a.startsWith("--")) {
                int eq = a.indexOf('=');
                if (eq > 0) {
                    map.put(a.substring(2, eq), a.substring(eq + 1));
                }
            }
        }
        return map;
    }

    private GrabLoadTest() {
    }
}