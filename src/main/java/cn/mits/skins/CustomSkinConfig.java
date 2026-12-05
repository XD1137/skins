package cn.mits.skins;

import java.io.IOException;
import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Properties;

/** Per-player URL skin settings for the Login-Hall lobby. */
final class CustomSkinConfig {
    private final Properties properties;

    private CustomSkinConfig(Properties properties) {
        this.properties = properties;
    }

    static CustomSkinConfig load(Path directory) throws IOException {
        Files.createDirectories(directory);
        Files.createDirectories(directory.resolve("cache"));
        Path file = directory.resolve("skins.properties");
        if (Files.notExists(file)) {
            Files.writeString(file, """
                    # MineSkin API key is optional, but recommended for better rate limits.
                    # Create a key at https://account.mineskin.org/keys
                    mineskin.api-key=

                    # Per-player URL overrides (Minecraft username is case-insensitive).
                    # skin.Example=url:https://example.com/skin.png
                    # Optional model: classic, slim, or unknown (auto detect).
                    # skin.Example.variant=slim
                    """);
        }

        Properties properties = new Properties();
        try (Reader reader = Files.newBufferedReader(file)) {
            properties.load(reader);
        }
        return new CustomSkinConfig(properties);
    }

    String apiKey() {
        return properties.getProperty("mineskin.api-key", "").trim();
    }

    CustomSkinSource sourceFor(String username) {
        String prefix = "skin." + username;
        String configured = null;
        String variantValue = "unknown";
        for (String propertyName : properties.stringPropertyNames()) {
            if (propertyName.equalsIgnoreCase(prefix)) {
                configured = properties.getProperty(propertyName);
            } else if (propertyName.equalsIgnoreCase(prefix + ".variant")) {
                variantValue = properties.getProperty(propertyName, "unknown");
            }
        }
        if (configured == null || configured.isBlank()) return null;

        String value = configured.trim();
        int separator = value.indexOf(':');
        if (separator <= 0 || separator == value.length() - 1) {
            throw new IllegalArgumentException("Invalid custom skin entry for " + username
                    + ". Expected url:https://...");
        }

        String type = value.substring(0, separator).trim().toLowerCase(Locale.ROOT);
        String target = value.substring(separator + 1).trim();
        String variant = variantValue.trim().toLowerCase(Locale.ROOT);
        if (!variant.equals("unknown") && !variant.equals("classic") && !variant.equals("slim")) {
            throw new IllegalArgumentException("Invalid skin variant for " + username + ": " + variant);
        }

        if (type.equals("url")) {
            if (!target.startsWith("https://") && !target.startsWith("http://")) {
                throw new IllegalArgumentException("Custom skin URL must use HTTP or HTTPS: " + target);
            }
            return new CustomSkinSource(CustomSkinSource.Type.URL, null, target, variant);
        }
        throw new IllegalArgumentException("Unsupported custom skin source for " + username + ": " + type
                + ". Only URL skins are supported.");
    }

    Path cacheDirectory() {
        return Path.of("plugins", "Login-Hall", "skins", "cache");
    }
}
