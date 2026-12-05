package cn.mits.skins;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import net.minestom.server.entity.Player;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.function.BiConsumer;

final class SkinWebUploadServer implements AutoCloseable {
    @FunctionalInterface interface UploadHandler { void upload(Player player, Path image) throws Exception; }

    private final Path directory;
    private final UploadHandler handler;
    private final Map<String, UploadSession> sessions = new ConcurrentHashMap<>();
    private final String baseUrl;
    private HttpServer server;

    SkinWebUploadServer(Path directory, UploadHandler handler) throws IOException {
        this.directory = directory;
        this.handler = handler;
        var properties = new java.util.Properties();
        Path file = directory.resolve("skins.properties");
        try (var reader = Files.newBufferedReader(file)) { properties.load(reader); }
        int port = Integer.parseInt(properties.getProperty("upload.port", "25580").trim());
        baseUrl = properties.getProperty("upload.public-base-url", "http://localhost:" + port).trim().replaceAll("/+$", "");
        server = HttpServer.create(new InetSocketAddress(properties.getProperty("upload.bind", "0.0.0.0"), port), 32);
        server.setExecutor(Executors.newFixedThreadPool(2, task -> {
            Thread thread = new Thread(task, "Login-Hall-Skin-Upload");
            thread.setDaemon(true);
            return thread;
        }));
        server.createContext("/", this::handle);
    }

    void start() { server.start(); }
    String publicBaseUrl() { return baseUrl; }

    String createUploadLink(Player player) {
        byte[] bytes = new byte[24];
        new SecureRandom().nextBytes(bytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        sessions.put(token, new UploadSession(player, System.currentTimeMillis() + 10 * 60 * 1000L));
        return baseUrl + "/upload/" + token;
    }

    private void handle(HttpExchange exchange) throws IOException {
        String path = exchange.getRequestURI().getPath();
        if (!path.startsWith("/upload/")) { respond(exchange, 404, "Not found"); return; }
        String token = path.substring("/upload/".length());
        UploadSession session = sessions.get(token);
        if (session == null || session.expiresAt < System.currentTimeMillis() || session.player.isRemoved()) {
            sessions.remove(token);
            respond(exchange, 410, "This upload link has expired. Run /skin upimage again.");
            return;
        }
        if (exchange.getRequestMethod().equals("GET")) {
            respond(exchange, 200, page(token), "text/html; charset=utf-8");
            return;
        }
        if (!exchange.getRequestMethod().equals("POST")) { respond(exchange, 405, "Method not allowed"); return; }
        String type = exchange.getRequestHeaders().getFirst("Content-Type");
        if (type == null || !type.toLowerCase().startsWith("image/png")) {
            respond(exchange, 415, "Please upload a PNG image.");
            return;
        }
        byte[] image = exchange.getRequestBody().readNBytes(2 * 1024 * 1024 + 1);
        if (image.length == 0 || image.length > 2 * 1024 * 1024) {
            respond(exchange, 413, "PNG must be smaller than 2 MiB.");
            return;
        }
        Path target = directory.resolve("players").resolve(session.player.getUsername() + "-upload.png");
        try {
            Files.createDirectories(target.getParent());
            Files.write(target, image);
            sessions.remove(token);
            handler.upload(session.player, target);
            respond(exchange, 202, "Upload received. Return to Minecraft; your skin will be applied when processing finishes.");
        } catch (Exception error) {
            respond(exchange, 500, "Could not process skin: " + error.getMessage());
        }
    }

    private static String page(String token) {
        return """
                <!doctype html><html lang="en"><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
                <title>Login-Hall Skin Upload</title><style>body{font:16px system-ui;max-width:560px;margin:48px auto;padding:0 18px;background:#10151e;color:#eef}
                main{background:#1b2432;padding:26px;border-radius:16px}input,button{font:inherit;margin:12px 0}button{padding:10px 18px;cursor:pointer}
                img{max-width:180px;image-rendering:pixelated}small{color:#aab}</style><main>
                <h1>Upload Minecraft Skin</h1><p>Select a 64×64 or 64×32 PNG skin (max 2 MiB).</p>
                <input id="file" type="file" accept="image/png"><p><img id="preview"></p>
                <button id="send">Upload skin</button><p id="status"></p><small>This one-time link expires after 10 minutes.</small></main>
                <script>
                const token='TOKEN';const file=document.querySelector('#file'),preview=document.querySelector('#preview'),status=document.querySelector('#status');
                file.onchange=()=>{const f=file.files[0];if(f)preview.src=URL.createObjectURL(f)};
                document.querySelector('#send').onclick=async()=>{const f=file.files[0];if(!f){status.textContent='Choose a PNG first.';return;}
                if(f.type!=='image/png'||f.size>2097152){status.textContent='Invalid PNG or file exceeds 2 MiB.';return;}
                status.textContent='Uploading…';try{const r=await fetch('/upload/'+token,{method:'POST',headers:{'Content-Type':'image/png'},body:f});
                status.textContent=await r.text();}catch(e){status.textContent='Upload failed: '+e;}};</script></html>
                """.replace("TOKEN", token);
    }

    private static void respond(HttpExchange exchange, int status, String body) throws IOException {
        respond(exchange, status, body, "text/plain; charset=utf-8");
    }
    private static void respond(HttpExchange exchange, int status, String body, String contentType) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", contentType);
        exchange.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
        exchange.sendResponseHeaders(status, bytes.length);
        try (var output = exchange.getResponseBody()) { output.write(bytes); }
    }
    @Override public void close() { if (server != null) server.stop(0); sessions.clear(); }

    private record UploadSession(Player player, long expiresAt) { }
}
