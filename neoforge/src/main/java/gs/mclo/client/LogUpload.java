package gs.mclo.client;

import com.google.gson.JsonParser;
import gs.mclo.api.LogReader;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Duration;
import java.util.concurrent.*;
import java.util.function.Supplier;

final class LogUpload {
    static final URI PRIMARY = URI.create("https://api.logs.maicraft.tech/1/log");
    static final URI BACKUP = URI.create("https://api.mclo.gs/1/log");
    private static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(8)).build();

    static CompletableFuture<String> upload(Path file, Supplier<CompletableFuture<Boolean>> consent) {
        return upload(file, consent, PRIMARY, BACKUP);
    }

    static CompletableFuture<String> upload(Path file, Supplier<CompletableFuture<Boolean>> consent,
                                             URI primary, URI backup) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) throw new IOException();
                String content = new LogReader(file).readLog().getContent();
                if (content.isBlank()) throw new IOException();
                return "content=" + URLEncoder.encode(content, StandardCharsets.UTF_8);
            } catch (IOException e) {
                throw new CompletionException(e);
            }
        }).thenCompose(body -> post(primary, "https://logs.maicraft.tech/", body)
                .exceptionallyCompose(error -> {
                    Throwable cause = error instanceof CompletionException ? error.getCause() : error;
                    if (!(cause instanceof IOException)) return CompletableFuture.failedFuture(cause);
                    return consent.get().thenCompose(yes -> yes
                            ? post(backup, "https://mclo.gs/", body)
                            : CompletableFuture.failedFuture(new CancellationException()));
                }));
    }

    private static CompletableFuture<String> post(URI api, String viewer, String body) {
        var request = HttpRequest.newBuilder(api).timeout(Duration.ofSeconds(30))
                .header("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
                .header("User-Agent", "mclogs-MAICraft/1.0 Minecraft/1.21.1")
                .POST(HttpRequest.BodyPublishers.ofString(body)).build();
        return HTTP.sendAsync(request, HttpResponse.BodyHandlers.ofString()).thenApply(response -> {
            int status = response.statusCode();
            if (status >= 500 || status == 408 || status == 429)
                throw new CompletionException(new IOException("HTTP " + status));
            if (status < 200 || status >= 300) throw new IllegalStateException("HTTP " + status);
            try {
                var json = JsonParser.parseString(response.body()).getAsJsonObject();
                if (json.has("success") && !json.get("success").getAsBoolean())
                    throw new IllegalArgumentException("Upload rejected");
                String id = json.get("id").getAsString();
                if (id.matches("[A-Za-z0-9_-]{1,128}")) return viewer + id;
            } catch (IllegalArgumentException rejected) {
                throw rejected;
            } catch (RuntimeException malformed) {
                throw new CompletionException(new IOException("Invalid upload response"));
            }
            throw new IllegalStateException("Invalid log ID");
        });
    }
}
