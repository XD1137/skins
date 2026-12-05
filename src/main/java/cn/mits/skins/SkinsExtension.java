package cn.mits.skins;

import cn.mits.loginhall.api.LobbyExtension;
import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.PlayerSkin;
import net.minestom.server.event.player.PlayerSkinInitEvent;
import net.minestom.server.event.player.PlayerSpawnEvent;

import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * Resolves official Mojang skins for players in the embedded Login-Hall lobby.
 * Lookups run off-thread; the signed textures property is passed to Minestom
 * without changing the player's UUID or authenticated identity.
 */
public final class SkinsExtension implements LobbyExtension {
    private static final long SKIN_CACHE_MILLIS = TimeUnit.HOURS.toMillis(6);
    private static final long MISS_CACHE_MILLIS = TimeUnit.MINUTES.toMillis(10);

    private final ConcurrentHashMap<String, CachedSkin> cache = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, CompletableFuture<PlayerSkin>> pending = new ConcurrentHashMap<>();
    private final ExecutorService lookups = Executors.newFixedThreadPool(2, task -> {
        Thread thread = new Thread(task, "Login-Hall-Skin-Lookup");
        thread.setDaemon(true);
        return thread;
    });

    @Override
    public void onEnable() {
        MinecraftServer.getGlobalEventHandler().addListener(PlayerSkinInitEvent.class, event -> {
            CachedSkin cached = cached(event.getPlayer().getUsername());
            if (cached != null && cached.skin() != null) {
                // Cached skins are applied before Minestom sends the initial player-list entry.
                event.setSkin(cached.skin());
            }
        });

        MinecraftServer.getGlobalEventHandler().addListener(PlayerSpawnEvent.class, event -> {
            if (!event.isFirstSpawn()) return;
            Player player = event.getPlayer();
            String username = player.getUsername();
            CachedSkin cached = cached(username);
            if (cached != null) {
                if (cached.skin() == null) {
                    System.out.println("[Skins] No official skin found for " + username);
                }
                return;
            }

            lookup(username).whenComplete((skin, error) -> {
                if (error != null) {
                    System.err.println("[Skins] Could not fetch skin for " + username + ": " + error);
                    return;
                }
                if (skin == null || player.isRemoved()) return;

                // setSkin respawns the player entity with the new signed texture property.
                player.scheduleNextTick(entity -> {
                    if (!player.isRemoved()) {
                        player.setSkin(skin);
                        System.out.println("[Skins] Applied official skin for " + username);
                    }
                });
            });
        });

        System.out.println("[Skins] Enabled for Login-Hall lobby only.");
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

    private CompletableFuture<PlayerSkin> lookup(String username) {
        String key = normalize(username);
        return pending.computeIfAbsent(key, ignored -> {
            CompletableFuture<PlayerSkin> future = new CompletableFuture<>();
            lookups.execute(() -> {
                try {
                    PlayerSkin skin = PlayerSkin.fromUsername(username);
                    long ttl = skin == null ? MISS_CACHE_MILLIS : SKIN_CACHE_MILLIS;
                    cache.put(key, new CachedSkin(skin, System.currentTimeMillis() + ttl));
                    future.complete(skin);
                } catch (Throwable error) {
                    future.completeExceptionally(error);
                } finally {
                    pending.remove(key, future);
                }
            });
            return future;
        });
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
