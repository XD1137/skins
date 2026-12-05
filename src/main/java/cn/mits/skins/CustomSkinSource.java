package cn.mits.skins;

record CustomSkinSource(Type type, String url, String variant) {
    enum Type { URL }

    String cacheKey() {
        return "url:" + url + ":" + variant;
    }
}
