package io.github.mojolowjo.entropybot.words;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.github.mojolowjo.entropybot.Quiet;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Stream;

/**
 * Words layer v5: the tiny model's helper program, llama.cpp's {@code llama-server}, which the mod starts itself the first
 * time a line needs the model (m0j 2026-11-30), on 127.0.0.1 and a free port, and stops when the game closes. A line the
 * rules answer never starts it. CPU by default; a GPU build of llama.cpp (CUDA or Vulkan) uses the GPU through
 * {@code -ngl}, which a CPU build ignores, so the mod does not care which build is installed.
 *
 * <p>Files, in {@code <game dir>/entropybot/words/}: {@code llama-server(.exe)} (directly or in a {@code llama/} folder,
 * with the DLLs of its zip) and one {@code .gguf} model (smol135-words-v6-q8.gguf). Missing ones are said ("words helper
 * is off: ..."), and the raw commands keep working; never a silent failure.
 *
 * <p>Adapter, no game types. Loader notes: none (plain Java: ProcessBuilder, java.net.http). Pure parts: WordModel.
 */
public final class WordHelper {
    private static org.slf4j.Logger log() { return org.slf4j.LoggerFactory.getLogger(WordHelper.class); }
    static final int GPU_LAYERS = 99; // structural: "all layers" to llama.cpp (a 135M model has 30)
    static final int CONTEXT = 2048; // structural: the bench's -c (a 30-id prompt is about 400 tokens)
    static final long READY_WAIT_MS = 30_000, ASK_TIMEOUT_MS = 20_000, POLL_MS = 250; // structural: model load and one answer, with room on a slow CPU

    private final Path dir;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build(); // structural: localhost
    private volatile Process proc;
    private volatile int port;
    /** One thread for the helper's start and calls (review 2026-12-05: never the common pool, never the game thread). */
    private final java.util.concurrent.ExecutorService worker = java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "entropybot-words-helper");
        t.setDaemon(true);
        return t;
    });
    /** The helper a game close stops: one hook for the whole game, not one per start. */
    private static volatile Process LIVE;
    static {
        Runtime.getRuntime().addShutdownHook(new Thread(() -> { Process p = LIVE; if (p != null) p.destroy(); }, "entropybot-words-helper-stop"));
    }
    private volatile boolean ready;

    public WordHelper(Path wordsDir) { this.dir = wordsDir; }

    /** What is missing, or null when the helper can start. */
    public String problem() {
        if (server() == null) return "no llama-server in " + dir + " (put llama.cpp's llama-server there, or in " + dir.resolve("llama") + ")";
        if (model() == null) return "no .gguf model in " + dir + " (smol135-words-v6-q8.gguf)";
        return null;
    }

    Path server() {
        for (Path p : List.of(dir.resolve("llama-server.exe"), dir.resolve("llama-server"), dir.resolve("llama").resolve("llama-server.exe"), dir.resolve("llama").resolve("llama-server")))
            if (Files.isRegularFile(p)) return p;
        return null;
    }

    Path model() {
        if (!Files.isDirectory(dir)) return null;
        try (Stream<Path> s = Files.list(dir)) {
            return s.filter(p -> p.getFileName().toString().endsWith(".gguf")).sorted().findFirst().orElse(null);
        } catch (IOException e) {
            Quiet.warn("WordHelper.model could not list " + dir, e);
            return null;
        }
    }

    /** Lock-free, so the game thread never waits on a start in progress. */
    public boolean running() { Process p = proc; return p != null && p.isAlive(); }

    /** Asks the model (starting the helper first if needed), off the game thread. Fails with a readable message. */
    public CompletableFuture<JsonObject> ask(JsonObject request) {
        return CompletableFuture.supplyAsync(() -> {
            String p = start();
            if (p != null) throw new IllegalStateException(p);
            HttpRequest r = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/completion"))
                    .timeout(Duration.ofMillis(ASK_TIMEOUT_MS)).header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(request.toString())).build();
            try {
                HttpResponse<String> res = http.send(r, HttpResponse.BodyHandlers.ofString());
                if (res.statusCode() != 200) throw new IllegalStateException("words helper answered HTTP " + res.statusCode() + ": " + cut(res.body()));   // structural: HTTP OK
                JsonObject body = JsonParser.parseString(res.body()).getAsJsonObject();
                String txt = body.has("content") ? body.get("content").getAsString().strip() : "";
                try {
                    return JsonParser.parseString(txt).getAsJsonObject();
                } catch (RuntimeException e) {
                    throw new IllegalStateException("the model's answer was not JSON: " + cut(txt));
                }
            } catch (IOException e) {
                throw new IllegalStateException("words helper did not answer: " + e.getMessage());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("words helper call interrupted");
            }
        }, worker);
    }

    /** Starts the helper and waits until its /health says ok; null when ready, else why not. */
    synchronized String start() {
        if (running() && ready) return null;
        String why = problem();
        if (why != null) return "words helper is off: " + why;
        if (!running()) {
            try (ServerSocket s = new ServerSocket(0)) { port = s.getLocalPort(); } catch (IOException e) { return "words helper: no free port: " + e.getMessage(); }
            List<String> cmd = new ArrayList<>(List.of(server().toString(), "-m", model().toString(), "--host", "127.0.0.1", "--port", String.valueOf(port),
                    "-c", String.valueOf(CONTEXT), "-ngl", String.valueOf(GPU_LAYERS)));
            try {
                proc = new ProcessBuilder(cmd).directory(server().getParent().toFile())
                        .redirectErrorStream(true).redirectOutput(dir.resolve("llama-server.log").toFile()).start();
            } catch (IOException e) {
                return "words helper did not start: " + e.getMessage();
            }
            ready = false;
            LIVE = proc;
            log().info("[entropybot] words: started llama-server (pid {}) on port {} with {}", proc.pid(), port, model().getFileName());
        }
        Process mine = proc;
        if (mine == null) return "words helper was stopped";
        long end = System.currentTimeMillis() + READY_WAIT_MS;
        while (System.currentTimeMillis() < end) {
            if (!mine.isAlive()) return "words helper stopped (exit " + mine.exitValue() + "); see " + dir.resolve("llama-server.log");
            try {
                HttpResponse<String> h = http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/health")).timeout(Duration.ofSeconds(2)).GET().build(), HttpResponse.BodyHandlers.ofString()); // structural: localhost
                if (h.statusCode() == 200) { ready = true; return null; } // structural: HTTP OK
            } catch (IOException e) { // silent: not listening yet while the model loads; the loop's end says so when it never comes up
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return "words helper start interrupted";
            }
            try { Thread.sleep(POLL_MS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); return "words helper start interrupted"; }
        }
        return "words helper did not get ready in " + READY_WAIT_MS / 1000 + " s; see " + dir.resolve("llama-server.log"); // structural: ms per s
    }

    /** Lock-free too: the start in progress, if any, sees the process gone and says so. */
    public void stop() {
        Process p = proc;
        if (p != null) p.destroy();
        proc = null;
        ready = false;
    }

    private static String cut(String s) {
        return s == null ? "" : s.length() > 120 ? s.substring(0, 120) + "..." : s; // structural: a chat line's room
    }
}
