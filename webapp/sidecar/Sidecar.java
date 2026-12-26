import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.schabi.newpipe.extractor.NewPipe;
import org.schabi.newpipe.extractor.ServiceList;
import org.schabi.newpipe.extractor.downloader.Downloader;
import org.schabi.newpipe.extractor.downloader.Request;
import org.schabi.newpipe.extractor.downloader.Response;
import org.schabi.newpipe.extractor.search.SearchInfo;
import org.schabi.newpipe.extractor.stream.AudioStream;
import org.schabi.newpipe.extractor.stream.DeliveryMethod;
import org.schabi.newpipe.extractor.stream.StreamInfo;
import org.schabi.newpipe.extractor.stream.StreamInfoItem;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Local NewPipe extractor for the browser build: search and direct audio URL. */
public final class Sidecar {
    private static final int MAX_QUERY = 512;
    private static final int MAX_RESULTS = 20;

    public static void main(String[] args) throws Exception {
        int port = args.length > 0 ? Integer.parseInt(args[0]) : 8099;
        NewPipe.init(new HttpDownloader());
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 0);
        server.createContext("/health", exchange -> send(exchange, 200, "ok"));
        server.createContext("/search", Sidecar::search);
        server.createContext("/resolve", Sidecar::resolve);
        server.setExecutor(java.util.concurrent.Executors.newFixedThreadPool(3));
        server.start();
        System.out.println("NewPipe sidecar on 127.0.0.1:" + port);
    }

    private static void search(HttpExchange exchange) throws IOException {
        if (!"GET".equals(exchange.getRequestMethod())) {
            send(exchange, 405, "{\"error\":\"method\"}");
            return;
        }
        String query = param(exchange, "q");
        if (query == null || query.isBlank() || query.length() > MAX_QUERY) {
            send(exchange, 400, "{\"error\":\"query\"}");
            return;
        }
        try {
            var extractor = ServiceList.YouTube.getSearchExtractor(query);
            extractor.fetchPage();
            StringBuilder json = new StringBuilder("[");
            int written = 0;
            for (var item : SearchInfo.getInfo(extractor).getRelatedItems()) {
                if (!(item instanceof StreamInfoItem stream)) continue;
                String url = stream.getUrl();
                String id = videoId(url);
                String title = clean(stream.getName());
                if (id == null || title.isEmpty()) continue;
                if (written > 0) json.append(',');
                json.append("{\"id\":\"").append(id).append('"')
                    .append(",\"title\":\"").append(escape(title)).append('"')
                    .append(",\"uploader\":\"").append(escape(clean(stream.getUploaderName()))).append('"')
                    .append(",\"durationMs\":").append(stream.getDuration() > 0 ? stream.getDuration() * 1000 : 0)
                    .append('}');
                written++;
                if (written >= MAX_RESULTS) break;
            }
            json.append(']');
            send(exchange, 200, json.toString());
        } catch (Exception error) {
            send(exchange, 502, "{\"error\":\"" + escape(String.valueOf(error.getMessage())) + "\"}");
        }
    }

    private static void resolve(HttpExchange exchange) throws IOException {
        if (!"GET".equals(exchange.getRequestMethod())) {
            send(exchange, 405, "{\"error\":\"method\"}");
            return;
        }
        String id = param(exchange, "v");
        if (id == null || !id.matches("[A-Za-z0-9_-]{11}")) {
            send(exchange, 400, "{\"error\":\"video\"}");
            return;
        }
        try {
            StreamInfo info = StreamInfo.getInfo(ServiceList.YouTube, "https://www.youtube.com/watch?v=" + id);
            AudioStream best = null;
            for (AudioStream stream : info.getAudioStreams()) {
                if (stream.getDeliveryMethod() != DeliveryMethod.PROGRESSIVE_HTTP || !stream.isUrl()) continue;
                if (stream.getContent() == null || stream.getContent().isBlank()) continue;
                if (!stream.getContent().startsWith("https://")) continue;
                if (best == null || stream.getAverageBitrate() > best.getAverageBitrate()) best = stream;
            }
            if (best == null) {
                send(exchange, 404, "{\"error\":\"no progressive audio stream\"}");
                return;
            }
            String mime = best.getFormat() == null ? "audio/mp4" : best.getFormat().getMimeType();
            send(exchange, 200, "{\"url\":\"" + escape(best.getContent()) + "\",\"mime\":\"" + escape(mime) + "\"}");
        } catch (Exception error) {
            send(exchange, 502, "{\"error\":\"" + escape(String.valueOf(error.getMessage())) + "\"}");
        }
    }

    private static String param(HttpExchange exchange, String name) {
        String raw = exchange.getRequestURI().getRawQuery();
        if (raw == null) return null;
        Map<String, String> values = new HashMap<>();
        for (String pair : raw.split("&")) {
            int split = pair.indexOf('=');
            if (split < 0) continue;
            values.put(
                URLDecoder.decode(pair.substring(0, split), StandardCharsets.UTF_8),
                URLDecoder.decode(pair.substring(split + 1), StandardCharsets.UTF_8));
        }
        return values.get(name);
    }

    static String videoId(String url) {
        if (url == null) return null;
        try {
            URI uri = URI.create(url);
            if (!"https".equals(uri.getScheme())) return null;
            String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
            if (host.equals("youtu.be")) {
                String path = uri.getPath();
                String id = path == null ? "" : path.replace("/", "");
                return id.matches("[A-Za-z0-9_-]{11}") ? id : null;
            }
            if (!host.endsWith("youtube.com")) return null;
            String query = uri.getRawQuery();
            if (query == null) return null;
            for (String pair : query.split("&")) {
                if (pair.startsWith("v=")) {
                    String id = URLDecoder.decode(pair.substring(2), StandardCharsets.UTF_8);
                    return id.matches("[A-Za-z0-9_-]{11}") ? id : null;
                }
            }
        } catch (IllegalArgumentException ignored) {
            return null;
        }
        return null;
    }

    private static String clean(String value) {
        return value == null ? "" : value.trim();
    }

    private static String escape(String value) {
        StringBuilder out = new StringBuilder(value.length() + 16);
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                default -> {
                    if (c < 0x20) out.append(String.format("\\u%04x", (int) c));
                    else out.append(c);
                }
            }
        }
        return out.toString();
    }

    private static void send(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        exchange.sendResponseHeaders(status, bytes.length);
        try (var output = exchange.getResponseBody()) {
            output.write(bytes);
        }
    }

    private static final class HttpDownloader extends Downloader {
        private final HttpClient client = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

        @Override
        public Response execute(Request request) throws IOException {
            try {
                HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(request.url()))
                    .timeout(Duration.ofSeconds(30));
                request.headers().forEach((name, values) -> values.forEach(value -> builder.header(name, value)));
                byte[] body = request.dataToSend();
                if ("POST".equalsIgnoreCase(request.httpMethod())) {
                    builder.POST(HttpRequest.BodyPublishers.ofByteArray(body == null ? new byte[0] : body));
                } else {
                    builder.method(request.httpMethod(), HttpRequest.BodyPublishers.noBody());
                }
                HttpResponse<String> response = client.send(builder.build(), HttpResponse.BodyHandlers.ofString());
                return new Response(response.statusCode(), response.body(), response.headers().map(), response.body(), request.url());
            } catch (InterruptedException error) {
                Thread.currentThread().interrupt();
                throw new IOException(error);
            }
        }
    }
}
