package gs.mclo.client;

import com.sun.net.httpserver.HttpServer;
import java.net.*;
import java.nio.file.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import static java.nio.charset.StandardCharsets.UTF_8;

public class UploadTest {
    static void check(boolean ok) {
        if (!ok) throw new AssertionError();
    }
    public static void main(String[] args) throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var status = new AtomicInteger(200);
        var calls = new AtomicInteger();
        var body = new AtomicReference<String>();
        var prompts = new AtomicInteger();
        var allow = new AtomicBoolean(true);
        var failBackup = new AtomicBoolean();
        server.createContext("/", exchange -> {
            boolean primary = exchange.getRequestURI().getPath().equals("/one");
            String data = URLDecoder.decode(new String(exchange.getRequestBody().readAllBytes(), UTF_8), UTF_8);
            if (primary) body.set(data);
            else {
                calls.incrementAndGet();
                check(data.equals(body.get()));
            }
            byte[] result = "{\"success\":true,\"id\":\"abc123\",\"url\":\"https://invalid.example/\"}".getBytes(UTF_8);
            exchange.sendResponseHeaders(primary ? status.get() : failBackup.get() ? 503 : 200, result.length);
            try (var out = exchange.getResponseBody()) { out.write(result); }
        });
        server.start();
        Path file = Files.createTempFile("client", ".log");
        try {
            Files.writeString(file, "Привет & 192.0.2.23");
            URI base = URI.create("http://127.0.0.1:" + server.getAddress().getPort());
            Callable<String> run = () -> LogUpload.upload(file, () -> {
                prompts.incrementAndGet();
                return CompletableFuture.completedFuture(allow.get());
            }, base.resolve("/one"), base.resolve("/two")).get(10, TimeUnit.SECONDS);
            check(run.call().equals("https://logs.maicraft.tech/abc123"));
            check(!body.get().contains("192.0.2.23") && body.get().startsWith("content=Привет &"));
            check(prompts.get() == 0 && calls.get() == 0);
            status.set(503);
            check(run.call().equals("https://mclo.gs/abc123"));
            check(calls.get() == 1);
            status.set(429);
            allow.set(false);
            expectFailure(run);
            check(prompts.get() == 2 && calls.get() == 1);
            status.set(413);
            expectFailure(run);
            check(prompts.get() == 2);
            allow.set(true);
            status.set(500);
            failBackup.set(true);
            expectFailure(run);
            check(calls.get() == 2);
            Files.delete(file);
            expectFailure(run);
            check(prompts.get() == 3 && calls.get() == 2);
            System.out.println("PASS: success, filtering, fallback, decline, 413, both down, missing file");
        } finally {
            server.stop(0);
            Files.deleteIfExists(file);
        }
    }

    static void expectFailure(Callable<String> run) throws Exception {
        try {
            run.call();
            throw new AssertionError();
        } catch (ExecutionException expected) { }
    }
}
