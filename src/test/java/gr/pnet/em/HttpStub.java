package gr.pnet.em;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import com.sun.net.httpserver.HttpServer;

/**
 * An HTTP server standing in for free5GC network functions: it answers each method and path with what a test set,
 * 404 otherwise, and records every request.
 */
public final class HttpStub implements AutoCloseable {

    public record Response(int status, String body) {
    }

    /** A request as received; the query string apart from the path. */
    public record Request(String method, String path, String query, Map<String, List<String>> headers, String body) {

        public String header(String name) {
            return headers.entrySet().stream().filter(e -> e.getKey().equalsIgnoreCase(name))
                    .map(e -> e.getValue().get(0)).findFirst().orElse(null);
        }
    }

    private final HttpServer server;
    private final Map<String, Response> responses = new ConcurrentHashMap<>();
    private final BlockingQueue<Request> requests = new LinkedBlockingQueue<>();

    private HttpStub(HttpServer server) {
        this.server = server;
    }

    public static HttpStub start() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            HttpStub stub = new HttpStub(server);
            server.createContext("/", exchange -> {
                String body;
                try (InputStream in = exchange.getRequestBody()) {
                    body = new String(in.readAllBytes(), StandardCharsets.UTF_8);
                }
                String method = exchange.getRequestMethod();
                String path = exchange.getRequestURI().getRawPath();
                stub.requests.add(new Request(method, path, exchange.getRequestURI().getRawQuery(),
                        Map.copyOf(exchange.getRequestHeaders()), body));
                Response response = stub.responses.getOrDefault(method + " " + path, new Response(404, ""));
                byte[] bytes = response.body().getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(response.status(), bytes.length == 0 ? -1 : bytes.length);
                try (OutputStream out = exchange.getResponseBody()) {
                    out.write(bytes);
                }
            });
            server.start();
            return stub;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public String url() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    public String url(String path) {
        return url() + path;
    }

    /** Answers the method and path with this status and JSON body from now on. */
    public HttpStub on(String method, String path, int status, String body) {
        responses.put(method + " " + path, new Response(status, body));
        return this;
    }

    /** Forgets every answer and request. */
    public void reset() {
        responses.clear();
        requests.clear();
    }

    /** The next request received, waiting a little for it; null if none came. */
    public Request take() {
        try {
            return requests.poll(2, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        }
    }

    /** The requests received so far, which are then forgotten. */
    public List<Request> drain() {
        List<Request> drained = new java.util.ArrayList<>();
        requests.drainTo(drained);
        return drained;
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
