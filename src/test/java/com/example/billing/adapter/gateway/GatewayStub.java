package com.example.billing.adapter.gateway;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * Payment gateway stub on a free local port: scripted replies per route (the last one repeats), optional delays,
 * a hold of the next charge until the test releases it, and a record of every request.
 */
public final class GatewayStub implements AutoCloseable {

    public static final String CHARGE = "POST /v1/charges";
    public static final String CHARGE_LOOKUP = "GET /v1/charges";
    public static final String REFUND = "POST /v1/refunds";
    public static final String REFUND_LOOKUP = "GET /v1/refunds";

    /** One request as the stub received it. */
    public record Recorded(String route, String query, String contentType, String idempotencyKey, String body) {
    }

    /** One scripted reply. */
    public record Reply(int status, String body, Duration delay) {

        public static Reply of(int status, String body) {
            return new Reply(status, body, Duration.ZERO);
        }

        public Reply delayed(Duration by) {
            return new Reply(status, body, by);
        }
    }

    private final HttpServer server;
    private final ExecutorService executor = Executors.newCachedThreadPool(runnable -> {
        Thread thread = new Thread(runnable, "gateway-stub");
        thread.setDaemon(true);
        return thread;
    });
    private final Map<String, Deque<Reply>> scripts = new HashMap<>();
    private final List<Recorded> requests = new CopyOnWriteArrayList<>();
    private volatile CountDownLatch heldArrived = new CountDownLatch(0);
    private volatile CountDownLatch release = new CountDownLatch(0);

    private GatewayStub() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(executor);
        server.createContext("/", this::handle);
        server.start();
        reset();
    }

    public static GatewayStub start() {
        try {
            return new GatewayStub();
        } catch (IOException ex) {
            throw new IllegalStateException(ex);
        }
    }

    public String baseUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    public static String chargeBody(String chargeId, String status, String declineCode) {
        String code = declineCode == null ? "null" : "\"" + declineCode + "\"";
        return "{\"chargeId\":\"" + chargeId + "\",\"status\":\"" + status + "\",\"declineCode\":" + code + "}";
    }

    public static String refundBody(String refundId, String status) {
        return "{\"refundId\":\"" + refundId + "\",\"status\":\"" + status + "\"}";
    }

    /** Default replies of the card: charges succeed as {@code ch_1}, refunds as {@code re_1}, lookups find nothing. */
    public synchronized void reset() {
        scripts.clear();
        requests.clear();
        release.countDown();
        script(CHARGE, Reply.of(201, chargeBody("ch_1", "SUCCEEDED", null)));
        script(REFUND, Reply.of(201, refundBody("re_1", "SUCCEEDED")));
        script(CHARGE_LOOKUP, Reply.of(404, ""));
        script(REFUND_LOOKUP, Reply.of(404, ""));
    }

    public synchronized void script(String route, Reply... replies) {
        scripts.put(route, new ArrayDeque<>(List.of(replies)));
    }

    /** The next charge waits until {@link #release()} before it answers. */
    public void holdNextCharge() {
        heldArrived = new CountDownLatch(1);
        release = new CountDownLatch(1);
    }

    public boolean awaitHeldCharge(Duration timeout) throws InterruptedException {
        return heldArrived.await(timeout.toMillis(), TimeUnit.MILLISECONDS);
    }

    public void release() {
        release.countDown();
    }

    public List<Recorded> requests(String route) {
        return requests.stream().filter(r -> r.route().equals(route)).toList();
    }

    public List<Recorded> requests() {
        return List.copyOf(requests);
    }

    @Override
    public void close() {
        release.countDown();
        server.stop(0);
        executor.shutdownNow();
    }

    private void handle(HttpExchange exchange) throws IOException {
        String route = exchange.getRequestMethod() + " " + exchange.getRequestURI().getPath();
        String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        requests.add(new Recorded(route, exchange.getRequestURI().getRawQuery(),
                exchange.getRequestHeaders().getFirst("Content-Type"),
                exchange.getRequestHeaders().getFirst("Idempotency-Key"), body));
        Reply reply = nextReply(route);
        holdIfRequested(route);
        pause(reply.delay());
        respond(exchange, reply);
    }

    private synchronized Reply nextReply(String route) {
        Deque<Reply> script = scripts.getOrDefault(route, new ArrayDeque<>(List.of(Reply.of(404, ""))));
        return script.size() > 1 ? script.poll() : script.peek();
    }

    private void holdIfRequested(String route) {
        if (CHARGE.equals(route) && heldArrived.getCount() > 0) {
            heldArrived.countDown();
            await(release);
        }
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await(30, TimeUnit.SECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }

    private static void pause(Duration delay) {
        try {
            Thread.sleep(delay);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }

    private static void respond(HttpExchange exchange, Reply reply) throws IOException {
        byte[] bytes = reply.body().getBytes(StandardCharsets.UTF_8);
        try (OutputStream out = exchange.getResponseBody()) {
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(reply.status(), bytes.length == 0 ? -1 : bytes.length);
            out.write(bytes);
        } finally {
            exchange.close();
        }
    }
}
