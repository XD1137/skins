package cn.mits.skins;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minestom.server.entity.PlayerSkin;

import java.io.IOException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

final class SkinCache {
    private static final long TTL_MILLIS = 30L * 24 * 60 * 60 * 1000;
    private final Path directory;

    SkinCache(Path directory) throws IOException {
        this.directory = directory;
        Files.createDirectories(directory);
    }

    PlayerSkin read(String username, CustomSkinSource source) {
        Path file = file(username, source);
        if (Files.notExists(file)) return null;
        try {
            JsonObject json = JsonParser.parseString(Files.readString(file)).getAsJsonObject();
            long savedAt = json.get("savedAt").getAsLong();
            if (System.currentTimeMillis() - savedAt > TTL_MILLIS) {
                Files.deleteIfExists(file);
                return null;
            }
            return new PlayerSkin(json.get("value").getAsString(), json.get("signature").getAsString());
        } catch (NoSuchAlgorithmException error) {
            System.err.println("[Skins] Ignoring invalid skin cache " + file + ": " + error.getMessage());
            return null;
        }
    }

    void write(String username, CustomSkinSource source, PlayerSkin skin) {
        Path file = file(username, source);
        try {
            JsonObject json = new JsonObject();
            json.addProperty("savedAt", System.currentTimeMillis());
            json.addProperty("value", skin.textures());
            json.addProperty("signature", skin.signature());
            Files.writeString(file, json.toString(), StandardCharsets.UTF_8);
        } catch (IOException error) {
            System.err.println("[Skins] Could not persist custom skin cache: " + error.getMessage());
        }
    }

    private Path file(String username, CustomSkinSource source) {
        String input = username.toLowerCase(java.util.Locale.ROOT) + "|" + source.cacheKey();
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(input.getBytes(StandardCharsets.UTF_8));
            return directory.resolve(HexFormat.of().formatHex(digest) + ".json");
        } catch (Exception error) {
            throw new IllegalStateException("SHA-256 is unavailable", error);
        }
    }
}
