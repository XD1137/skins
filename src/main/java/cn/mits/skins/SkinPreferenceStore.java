package cn.mits.skins;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minestom.server.entity.PlayerSkin;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Locale;

final class SkinPreferenceStore {
    private final Path directory;

    SkinPreferenceStore(Path directory) throws IOException {
        this.directory = directory.resolve("preferences");
        Files.createDirectories(this.directory);
    }

    synchronized void save(String username, PlayerSkin skin) throws IOException {
        JsonObject json = new JsonObject();
        json.addProperty("username", username);
        json.addProperty("value", skin.textures());
        json.addProperty("signature", skin.signature());
        Files.writeString(file(username), json.toString(), StandardCharsets.UTF_8);
    }

    synchronized PlayerSkin load(String username) {
        Path file = file(username);
        if (Files.notExists(file)) return null;
        try {
            JsonObject json = JsonParser.parseString(Files.readString(file)).getAsJsonObject();
            return new PlayerSkin(json.get("value").getAsString(), json.get("signature").getAsString());
        } catch (IOException | RuntimeException error) {
            System.err.println("[Skins] Invalid saved preference for " + username + ": " + error.getMessage());
            return null;
        }
    }

    synchronized void clear(String username) throws IOException {
        Files.deleteIfExists(file(username));
    }

    private Path file(String username) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(
                    username.toLowerCase(Locale.ROOT).getBytes(StandardCharsets.UTF_8));
            return directory.resolve(HexFormat.of().formatHex(digest) + ".json");
        } catch (NoSuchAlgorithmException error) {
            throw new IllegalStateException("SHA-256 is unavailable", error);
        }
    }
}
