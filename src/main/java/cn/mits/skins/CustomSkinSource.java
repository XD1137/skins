package cn.mits.skins;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;

record CustomSkinSource(Type type, Path image, String url, String variant) {
    enum Type { PNG, URL }

    String cacheKey() {
        if (type == Type.URL) return "url:" + url + ":" + variant;
        try {
            byte[] bytes = Files.readAllBytes(image);
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(bytes);
            return "png:" + HexFormat.of().formatHex(digest) + ":" + variant;
        } catch (Exception error) {
            // Missing/invalid files still receive a stable cache key; the actual
            // file validation and fallback are handled by the skin resolver.
            return "png:" + image.toAbsolutePath().normalize() + ":" + variant;
        }
    }
}
