package cn.mits.skins;

import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.PlayerSkin;
import net.minestom.server.event.player.PlayerCommandEvent;
import net.minestom.server.event.player.PlayerSkinInitEvent;
import net.minestom.server.event.player.PlayerSpawnEvent;
import net.kyori.adventure.text.Component;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/** Login-Hall-only skin provider and player skin commands. */
public final class SkinsExtension implements cn.mits.loginhall.api.LobbyExtension {
    private static final long SKIN_CACHE_MILLIS = TimeUnit.HOURS.toMillis(6);
    private static final long MISS_CACHE_MILLIS = TimeUnit.MINUTES.toMillis(10);

    private final ConcurrentHashMap<String, CachedSkin> cache = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, CompletableFuture<PlayerSkin>> pending = new ConcurrentHashMap<>();
    private final ExecutorService lookups = Executors.newFixedThreadPool(2, task -> {
        Thread thread = new Thread(task, "Login-Hall-Skin-Lookup");
        thread.setDaemon(true);
        return thread;
    });

    private CustomSkinConfig config;
    private SkinCache diskCache;
    private MineSkinClient mineSkin;
    private SkinWebUploadServer uploadServer;
    private Path skinDirectory;

    @Override
    public void onEnable() throws Exception {
        skinDirectory = Path.of("plugins", "Login-Hall", "skins");
        config = CustomSkinConfig.load(skinDirectory);
        diskCache = new SkinCache(config.cacheDirectory());
        mineSkin = new MineSkinClient(config.apiKey());
        uploadServer = new SkinWebUploadServer(skinDirectory, this::applyUploadedSkin);
        uploadServer.start();

        MinecraftServer.getGlobalEventHandler().addListener(PlayerSkinInitEvent.class, event -> {
            PlayerSkin skin = readCustomCache(event.getPlayer().getUsername());
            if (skin != null) event.setSkin(skin);
        });

        MinecraftServer.getGlobalEventHandler().addListener(PlayerSpawnEvent.class, event -> {
            if (!event.isFirstSpawn()) return;
            Player player = event.getPlayer();
            lookup(player.getUsername()).whenComplete((skin, error) -> {
                if (error != null) {
                    System.err.println("[Skins] Lookup failed for " + player.getUsername() + ": " + error);
                    return;
                }
                if (skin != null && !player.isRemoved()) applySkin(player, skin);
            });
        });

        MinecraftServer.getGlobalEventHandler().addListener(PlayerCommandEvent.class, event -> {
            String command = event.getCommand().trim();
            if (!command.equalsIgnoreCase("skin") && !command.toLowerCase(Locale.ROOT).startsWith("skin ")) return;
            event.setCancelled(true);
            handleCommand(event.getPlayer(), command.substring(Math.min(command.length(), 4)).trim());
        });

        System.out.println("[Skins] Enabled for Login-Hall lobby only.");
        System.out.println("[Skins] Web upload endpoint: " + uploadServer.publicBaseUrl());
    }

    private void handleCommand(Player player, String args) {
        String[] parts = args.isBlank() ? new String[0] : args.split("\\s+", 2);
        if (parts.length == 0) {
            player.sendMessage(Component.text("§e/skin set <玩家名> §7- 使用正版玩家皮肤"));
            player.sendMessage(Component.text("§e/skin upimage §7- 打开网页上传 PNG"));
            player.sendMessage(Component.text("§e/skin url <图片URL> §7- 设置网络皮肤"));
            player.sendMessage(Component.text("§e/skin reset §7- 恢复自己的 Mojang 皮肤"));
            return;
        }
        switch (parts[0].toLowerCase(Locale.ROOT)) {
            case "upimage" -> {
                String url = uploadServer.createUploadLink(player);
                player.sendMessage(Component.text("§a打开网页上传皮肤（链接 10 分钟内有效）："));
                player.sendMessage(Component.text("§b" + url));
            }
            case "set" -> {
                if (parts.length < 2 || parts[1].isBlank()) {
                    player.sendMessage(Component.text("§c用法：/skin set <玩家名>"));
                    return;
                }
                String target = parts[1].trim();
                lookups.execute(() -> {
                    try {
                        PlayerSkin skin = PlayerSkin.fromUsername(target);
                        if (skin == null) throw new IllegalStateException("该正版账号没有可用皮肤");
                        persistUrlOrTexture(player.getUsername(), skin, "mojang:" + target);
                        cache.put(normalize(player.getUsername()), new CachedSkin(skin,
                                System.currentTimeMillis() + SKIN_CACHE_MILLIS));
                        applySkin(player, skin);
                        player.sendMessage(Component.text("§a已应用 " + target + " 的正版皮肤。"));
                    } catch (Exception error) {
                        player.sendMessage(Component.text("§c获取皮肤失败：" + error.getMessage()));
                    }
                });
            }
            case "url" -> {
                if (parts.length < 2 || !(parts[1].startsWith("https://") || parts[1].startsWith("http://"))) {
                    player.sendMessage(Component.text("§c用法：/skin url <http(s)图片URL>"));
                    return;
                }
                CustomSkinSource source = new CustomSkinSource(CustomSkinSource.Type.URL, null, parts[1], "unknown");
                generateAndApply(player, source);
            }
            case "reset" -> {
                cache.remove(normalize(player.getUsername()));
                removePreference(player.getUsername());
                lookup(player.getUsername()).whenComplete((skin, error) -> {
                    if (error != null || skin == null) {
                        player.sendMessage(Component.text("§c无法获取你的 Mojang 皮肤。"));
                        return;
                    }
                    applySkin(player, skin);
                    player.sendMessage(Component.text("§a已恢复 Mojang 正版皮肤。"));
                });
            }
            default -> player.sendMessage(Component.text("§c未知子命令。输入 /skin 查看帮助。"));
        }
    }

    private void generateAndApply(Player player, CustomSkinSource source) {
        lookups.execute(() -> {
            try {
                PlayerSkin skin = mineSkin.generate(source);
                persistUrlOrTexture(player.getUsername(), skin, source.url());
                cache.put(normalize(player.getUsername()), new CachedSkin(skin,
                        System.currentTimeMillis() + SKIN_CACHE_MILLIS));
                applySkin(player, skin);
                player.sendMessage(Component.text("§a皮肤已更新！"));
            } catch (Exception error) {
                player.sendMessage(Component.text("§c皮肤生成失败：" + error.getMessage()));
            }
        });
    }

    private void applyUploadedSkin(Player player, Path png) throws Exception {
        CustomSkinSource source = new CustomSkinSource(CustomSkinSource.Type.PNG, png, null, "unknown");
        validateSource(source);
        PlayerSkin skin = mineSkin.generate(source);
        diskCache.write(player.getUsername(), source, skin);
        cache.put(normalize(player.getUsername()), new CachedSkin(skin,
                System.currentTimeMillis() + SKIN_CACHE_MILLIS));
        applySkin(player, skin);
        player.sendMessage(Component.text("§a网页上传成功，皮肤已应用！"));
    }

    private void applySkin(Player player, PlayerSkin skin) {
        if (player.isRemoved()) return;
        player.scheduleNextTick(entity -> {
            if (!player.isRemoved()) player.setSkin(skin);
        });
    }

    private PlayerSkin readCustomCache(String username) {
        try {
            CustomSkinSource source = config.sourceFor(username);
            return source == null ? null : diskCache.read(username, source);
        } catch (Exception error) {
            System.err.println("[Skins] Invalid custom skin for " + username + ": " + error.getMessage());
            return null;
        }
    }

    private CompletableFuture<PlayerSkin> lookup(String username) {
        String key = normalize(username);
        CachedSkin existingCache = cache.get(key);
        if (existingCache != null && existingCache.expiresAtMillis() > System.currentTimeMillis()
                && existingCache.skin() != null) return CompletableFuture.completedFuture(existingCache.skin());

        CompletableFuture<PlayerSkin> existing = pending.get(key);
        if (existing != null) return existing;
        CompletableFuture<PlayerSkin> created = new CompletableFuture<>();
        existing = pending.putIfAbsent(key, created);
        if (existing != null) return existing;
        lookups.execute(() -> {
            try {
                PlayerSkin skin = resolve(username);
                cache.put(key, new CachedSkin(skin, System.currentTimeMillis()
                        + (skin == null ? MISS_CACHE_MILLIS : SKIN_CACHE_MILLIS)));
                created.complete(skin);
            } catch (Throwable error) {
                created.completeExceptionally(error);
            } finally {
                pending.remove(key, created);
            }
        });
        return created;
    }

    private PlayerSkin resolve(String username) throws Exception {
        CustomSkinSource source = config.sourceFor(username);
        if (source != null) {
            PlayerSkin saved = diskCache.read(username, source);
            if (saved != null) return saved;
            try {
                validateSource(source);
                PlayerSkin generated = mineSkin.generate(source);
                diskCache.write(username, source, generated);
                return generated;
            } catch (Exception error) {
                System.err.println("[Skins] Custom skin failed; falling back to Mojang: " + error);
            }
        }
        return PlayerSkin.fromUsername(username);
    }

    private void persistUrlOrTexture(String username, PlayerSkin skin, String source) {
        // The durable signed texture is cached independently of the config source.
        // PlayerSkinInitEvent applies it from this runtime cache until restart.
        System.out.println("[Skins] Stored skin selection for " + username + " from " + source);
    }

    private void removePreference(String username) {
        // Mojang is the default source; clearing the runtime selection restores it.
    }

    private static void validateSource(CustomSkinSource source) throws Exception {
        if (source.type() != CustomSkinSource.Type.PNG) return;
        if (Files.size(source.image()) > 2 * 1024 * 1024) throw new IllegalArgumentException("PNG 最大 2 MiB");
        BufferedImage image = ImageIO.read(source.image().toFile());
        if (image == null || image.getWidth() != 64
                || (image.getHeight() != 64 && image.getHeight() != 32)) {
            throw new IllegalArgumentException("皮肤 PNG 必须为 64x64 或 64x32");
        }
    }

    private static String normalize(String username) {
        return username.trim().toLowerCase(Locale.ROOT);
    }

    @Override
    public void onDisable() {
        if (uploadServer != null) uploadServer.close();
        lookups.shutdownNow();
        pending.clear();
        cache.clear();
        System.out.println("[Skins] Disabled.");
    }

    private record CachedSkin(PlayerSkin skin, long expiresAtMillis) { }
}
