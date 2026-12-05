package cn.mits.skins;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minestom.server.entity.PlayerSkin;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.Duration;
import java.util.UUID;

/**
 * Converts custom PNG/URL images into Mojang-compatible signed texture properties.
 * MineSkin owns the signing operation; the returned value/signature are passed
 * unchanged to Minestom.
 */
final class MineSkinClient {
    private static final URI QUEUE_URI = URI.create("https://api.mineskin.org/v2/queue");
    private final HttpClient client = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(15))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();
    private final String apiKey;

    MineSkinClient(String apiKey) {
        this.apiKey = apiKey;
    }

    PlayerSkin generate(CustomSkinSource source) throws Exception {
        HttpRequest request = source.type() == CustomSkinSource.Type.PNG
                ? pngRequest(source)
                : urlRequest(source);
        JsonObject response = send(request);
        JsonObject skin = response.has("skin") && response.get("skin").isJsonObject()
                ? response.getAsJsonObject("skin") : null;

        if (skin == null) {
            JsonObject job = response.has("job") && response.get("job").isJsonObject()
                    ? response.getAsJsonObject("job") : null;
            if (job == null) {
                throw new IOException("MineSkin response contains neither a completed skin nor a job.");
            }
            String jobId = firstString(job, "id", "uuid", "jobId");
            if (jobId == null && response.has("jobId") && response.get("jobId").isJsonPrimitive()) {
                jobId = response.get("jobId").getAsString();
            }
            if (jobId == null) {
                throw new IOException("MineSkin response contains a job without an ID: " + job);
            }
            skin = awaitJob(jobId);
        }

        JsonObject texture = skin.getAsJsonObject("texture");
        JsonObject data = texture.getAsJsonObject("data");
        String value = data.get("value").getAsString();
        String signature = data.get("signature").getAsString();
        if (value.isBlank() || signature.isBlank()) {
            throw new IOException("MineSkin returned an empty texture value or signature.");
        }
        return new PlayerSkin(value, signature);
    }

    private HttpRequest urlRequest(CustomSkinSource source) {
        JsonObject body = new JsonObject();
        body.addProperty("url", source.url());
        body.addProperty("variant", source.variant());
        body.addProperty("visibility", "unlisted");
        return requestBuilder(QUEUE_URI)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body.toString(), StandardCharsets.UTF_8))
                .build();
    }

    private HttpRequest pngRequest(CustomSkinSource source) throws IOException {
        if (Files.notExists(source.image()) || !Files.isRegularFile(source.image())) {
            throw new IOException("Custom skin PNG does not exist: " + source.image());
        }
        long size = Files.size(source.image());
        if (size <= 0 || size > 2 * 1024 * 1024) {
            throw new IOException("Custom skin PNG must be between 1 byte and 2 MiB.");
        }

        String boundary = "----NekoGateSkin" + UUID.randomUUID().toString().replace("-", "");
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        writeField(body, boundary, "variant", source.variant());
        writeField(body, boundary, "visibility", "unlisted");

        body.write(("--" + boundary + "\r\n"
                + "Content-Disposition: form-data; name=\"file\"; filename=\"skin.png\"\r\n"
                + "Content-Type: image/png\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        body.write(Files.readAllBytes(source.image()));
        body.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));

        return requestBuilder(QUEUE_URI)
                .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                .POST(HttpRequest.BodyPublishers.ofByteArray(body.toByteArray()))
                .build();
    }

    private static void writeField(ByteArrayOutputStream body, String boundary,
                                   String name, String value) throws IOException {
        body.write(("--" + boundary + "\r\n"
                + "Content-Disposition: form-data; name=\"" + name + "\"\r\n\r\n"
                + value + "\r\n").getBytes(StandardCharsets.UTF_8));
    }

    private HttpRequest.Builder requestBuilder(URI uri) {
        HttpRequest.Builder builder = HttpRequest.newBuilder(uri)
                .timeout(Duration.ofSeconds(30))
                .header("Accept", "application/json")
                .header("User-Agent", "NekoGate-Skins/1.1");
        if (!apiKey.isBlank()) builder.header("Authorization", "Bearer " + apiKey);
        return builder;
    }

    private static String firstString(JsonObject object, String... keys) {
        for (String key : keys) {
            if (object.has(key) && object.get(key).isJsonPrimitive()) {
                return object.get(key).getAsString();
            }
        }
        return null;
    }

    private JsonObject awaitJob(String jobId) throws Exception {
        URI uri = URI.create("https://api.mineskin.org/v2/queue/" + jobId);
        long deadline = System.nanoTime() + Duration.ofSeconds(90).toNanos();
        while (System.nanoTime() < deadline) {
            Thread.sleep(1_000);
            JsonObject response = send(requestBuilder(uri).GET().build());
            if (response.has("skin") && response.get("skin").isJsonObject()) {
                return response.getAsJsonObject("skin");
            }
            if (response.has("job") && response.get("job").isJsonObject()) {
                JsonObject job = response.getAsJsonObject("job");
                String status = job.has("status") ? job.get("status").getAsString() : "";
                if (status.equalsIgnoreCase("failed")) {
                    throw new IOException("MineSkin generation job failed: " + job);
                }
            }
        }
        throw new IOException("Timed out waiting for MineSkin job " + jobId);
    }

    private JsonObject send(HttpRequest request) throws IOException, InterruptedException {
        HttpResponse<String> response = client.send(request,
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new IOException("MineSkin API returned HTTP " + response.statusCode()
                    + ": " + response.body());
        }
        JsonElement parsed = JsonParser.parseString(response.body());
        if (!parsed.isJsonObject()) throw new IOException("MineSkin returned invalid JSON.");
        JsonObject object = parsed.getAsJsonObject();
        if (object.has("success") && !object.get("success").getAsBoolean()) {
            throw new IOException("MineSkin rejected the custom skin: " + object);
        }
        return object;
    }
}
