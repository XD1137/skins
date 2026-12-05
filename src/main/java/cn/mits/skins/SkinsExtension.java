package cn.mits.skins;

import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.PlayerSkin;
import net.minestom.server.event.player.PlayerSkinInitEvent;
import net.minestom.server.event.player.PlayerSpawnEvent;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.nio.file.Path;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * Login-Hall-only skin provider.
 *
 * Per-player custom PNG/URL skins take priority. If custom generation fails,
 * the player's Mojang account skin is used as a fallback.
 */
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

    @Override
    public void onEnable() throws Exception {
        Path skinDirectory = Path.of("plugins", "Login-Hall", "skins");
        this.config = CustomSkinConfig.load(skinDirectory);
        this.diskCache = new SkinCache(config.cacheDirectory());
        this.mineSkin = new MineSkinClient(config.apiKey());

        if (config.apiKey().isBlank()) {
            System.out.println("[Skins] MineSkin API key is not configured; anonymous generation limits may apply.");
        }

        MinecraftServer.getGlobalEventHandler().addListener(PlayerSkinInitEvent.class, event -> {
            String username = event.getPlayer().getUsername();
            CachedSkin cached = cached(username);
            if (cached != null && cached.skin() != null) {
                event.setSkin(cached.skin());
                return;
            }

            // Disk cache is used for custom skins so they can be present in the
            // very first player-info packet after a server restart.
            PlayerSkin customCached = readCustomCache(username);
            if (customCached != null) {
                cache.put(normalize(username), new CachedSkin(customCached,
                        System.currentTimeMillis() + SKIN_CACHE_MILLIS));
                event.setSkin(customCached);
            }
        });

        MinecraftServer.getGlobalEventHandler().addListener(PlayerSpawnEvent.class, event -> {
            if (!event.isFirstSpawn()) return;
            Player player = event.getPlayer();
            String username = player.getUsername();
            CachedSkin cached = cached(username);
            if (cached != null) return;

            lookup(username).whenComplete((skin, error) -> {
                if (error != null) {
                    System.err.println("[Skins] Skin lookup failed for " + username + ": " + error);
                    return;
                }
                if (skin == null || player.isRemoved()) return;

                // setSkin refreshes the player profile and entity for all viewers.
                player.scheduleNextTick(entity -> {
                    if (!player.isRemoved()) {
                        player.setSkin(skin);
                        System.out.println("[Skins] Applied skin for " + username);
                    }
                });
            });
        });

        System.out.println("[Skins] Enabled for Login-Hall lobby only.");
        System.out.println("[Skins] Custom skin config: " + skinDirectory.resolve("skins.properties"));
    }

    private CachedSkin cached(String username) {
        String key = normalize(username);
        CachedSkin entry = cache.get(key);
        if (entry == null) return null;
        if (entry.expiresAtMillis() <= System.currentTimeMillis()) {
            cache.remove(key, entry);
            return null;
        }
        return entry;
    }

    private PlayerSkin readCustomCache(String username) {
        try {
            CustomSkinSource source = config.sourceFor(username);
            return source == null ? null : diskCache.read(username, source);
        } catch (Exception error) {
            System.err.println("[Skins] Invalid custom skin config for " + username
                    + ": " + error.getMessage());
            return null;
        }
    }

    private CompletableFuture<PlayerSkin> lookup(String username) {
        String key = normalize(username);
        CompletableFuture<PlayerSkin> existing = pending.get(key);
        if (existing != null) return existing;

        CompletableFuture<PlayerSkin> created = new CompletableFuture<>();
        existing = pending.putIfAbsent(key, created);
        if (existing != null) return existing;

        try {
            lookups.execute(() -> {
                try {
                    PlayerSkin skin = resolve(username);
                    long ttl = skin == null ? MISS_CACHE_MILLIS : SKIN_CACHE_MILLIS;
                    cache.put(key, new CachedSkin(skin, System.currentTimeMillis() + ttl));
                    created.complete(skin);
                } catch (Throwable error) {
                    created.completeExceptionally(error);
                } finally {
                    pending.remove(key, created);
                }
            });
        } catch (RuntimeException error) {
            pending.remove(key, created);
            created.completeExceptionally(error);
        }
        return created;
    }

    private PlayerSkin resolve(String username) throws Exception {
        CustomSkinSource source = null;
        try {
            source = config.sourceFor(username);
        } catch (Exception error) {
            System.err.println("[Skins] Invalid custom skin for " + username
                    + "; falling back to Mojang: " + error.getMessage());
        }

        if (source != null) {
            PlayerSkin cachedCustom = diskCache.read(username, source);
            if (cachedCustom != null) {
                System.out.println("[Skins] Loaded custom skin cache for " + username);
                return cachedCustom;
            }

            try {
                validateSource(source);
                PlayerSkin generated = mineSkin.generate(source);
                diskCache.write(username, source, generated);
                System.out.println("[Skins] Generated custom skin for " + username);
                return generated;
            } catch (Exception error) {
                System.err.println("[Skins] Custom skin failed for " + username
                        + "; falling back to Mojang: " + error.getMessage());
            }
        }

        PlayerSkin official = PlayerSkin.fromUsername(username);
        if (official == null) {
            System.out.println("[Skins] No Mojang skin found for " + username);
        } else {
            System.out.println("[Skins] Loaded Mojang skin for " + username);
        }
        return official;
    }

    private static void validateSource(CustomSkinSource source) throws Exception {
        if (source.type() != CustomSkinSource.Type.PNG) return;
        BufferedImage image = ImageIO.read(source.image().toFile());
        if (image == null) throw new IllegalArgumentException("File is not a valid PNG image.");
        int width = image.getWidth();
        int height = image.getHeight();
        if (width != 64 || (height != 64 && height != 32)) {
            throw new IllegalArgumentException("Minecraft skin PNG must be 64x64 or 64x32; got "
                    + width + "x" + height + ".");
        }
    }

    private static String normalize(String username) {
        return username.trim().toLowerCase(Locale.ROOT);
    }

    @Override
    public void onDisable() {
        lookups.shutdownNow();
        pending.clear();
        cache.clear();
        System.out.println("[Skins] Disabled.");
    }

    private record CachedSkin(PlayerSkin skin, long expiresAtMillis) { }
}
