package cn.mits.skins;

import java.nio.file.Path;

record CustomSkinSource(Type type, Path image, String url, String variant) {
    enum Type { PNG, URL }

    String cacheKey() {
        return type == Type.PNG ? "png:" + image.toAbsolutePath().normalize() + ":" + variant
                : "url:" + url + ":" + variant;
    }
}
