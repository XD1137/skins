package cn.mits.skins;

import net.minestom.server.MinecraftServer;
import net.minestom.server.command.builder.Command;
import net.minestom.server.command.builder.arguments.ArgumentType;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.PlayerSkin;
import net.minestom.server.event.player.PlayerSkinInitEvent;
import net.minestom.server.event.player.PlayerSpawnEvent;
import net.kyori.adventure.text.Component;

import java.io.IOException;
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
    private SkinPreferenceStore preferences;

    @Override
    public void onEnable() throws IOException {
        LobbyApiCompatibility.verify();
        var skinDirectory = java.nio.file.Path.of("plugins", "Login-Hall", "skins");
        config = CustomSkinConfig.load(skinDirectory);
        diskCache = new SkinCache(config.cacheDirectory());
        preferences = new SkinPreferenceStore(skinDirectory);
        mineSkin = new MineSkinClient(config.apiKey());

        MinecraftServer.getGlobalEventHandler().addListener(PlayerSkinInitEvent.class, event -> {
            PlayerSkin skin = preferences.load(event.getPlayer().getUsername());
            if (skin == null) skin = readCustomCache(event.getPlayer().getUsername());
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

        registerCommands();
        System.out.println("[Skins] Enabled for Login-Hall lobby only.");
    }

    /**
     * Register a real Minestom command tree so clients can discover and
     * complete /skin subcommands instead of relying on chat-event parsing.
     */
    private void registerCommands() {
        Command skin = new Command("skin");
        skin.setDefaultExecutor((sender, context) -> {
            if (sender instanceof Player player) showHelp(player);
        });

        var setLiteral = ArgumentType.Literal("set");
        var playerName = ArgumentType.Word("player");
        skin.addSyntax((sender, context) -> {
            if (sender instanceof Player player) {
                handleCommand(player, "set " + context.get(playerName));
            }
        }, setLiteral, playerName);

        var urlLiteral = ArgumentType.Literal("url");
        var skinUrl = ArgumentType.Word("url");
        skin.addSyntax((sender, context) -> {
            if (sender instanceof Player player) {
                handleCommand(player, "url " + context.get(skinUrl));
            }
        }, urlLiteral, skinUrl);

        skin.addSyntax((sender, context) -> {
            if (sender instanceof Player player) handleCommand(player, "reset");
        }, ArgumentType.Literal("reset"));

        MinecraftServer.getCommandManager().register(skin);
    }

    private void showHelp(Player player) {
        player.sendMessage(Component.text("§e/skin set <正版玩家名> §7- 使用正版账号皮肤"));
        player.sendMessage(Component.text("§e/skin url <图片URL> §7- 使用网络皮肤"));
        player.sendMessage(Component.text("§e/skin reset §7- 恢复自己的正版皮肤"));
    }

    private void handleCommand(Player player, String args) {
        String[] parts = args.isBlank() ? new String[0] : args.split("\\s+", 2);
        if (parts.length == 0) {
            showHelp(player);
            return;
        }
        switch (parts[0].toLowerCase(Locale.ROOT)) {
            case "set" -> {
                if (parts.length < 2 || parts[1].isBlank()) {
                    player.sendMessage(Component.text("§c用法：/skin set <正版玩家名>"));
                    return;
                }
                String target = parts[1].trim();
                lookups.execute(() -> {
                    try {
                        PlayerSkin skin = PlayerSkin.fromUsername(target);
                        if (skin == null) throw new IllegalStateException("该正版账号没有可用皮肤");
                        preferences.save(player.getUsername(), skin);
                        cache.put(normalize(player.getUsername()), new CachedSkin(skin,
                                System.currentTimeMillis() + SKIN_CACHE_MILLIS));
                        applySkin(player, skin);
                        player.sendMessage(Component.text("§a已应用 " + target + " 的正版皮肤。"));
                    } catch (IOException | RuntimeException error) {
                        player.sendMessage(Component.text("§c获取正版皮肤失败：" + error.getMessage()));
                    }
                });
            }
            case "url" -> {
                if (parts.length < 2 || !(parts[1].startsWith("https://") || parts[1].startsWith("http://"))) {
                    player.sendMessage(Component.text("§c用法：/skin url <http(s)图片URL>"));
                    return;
                }
                CustomSkinSource source = new CustomSkinSource(CustomSkinSource.Type.URL, parts[1], "unknown");
                generateAndApply(player, source);
            }
            case "reset" -> {
                try {
                    preferences.clear(player.getUsername());
                } catch (IOException error) {
                    player.sendMessage(Component.text("§c重置失败：" + error.getMessage()));
                    return;
                }
                cache.remove(normalize(player.getUsername()));
                lookup(player.getUsername()).whenComplete((skin, error) -> {
                    if (error != null || skin == null) {
                        player.sendMessage(Component.text("§c无法获取你的正版皮肤。"));
                        return;
                    }
                    applySkin(player, skin);
                    player.sendMessage(Component.text("§a已恢复自己的正版皮肤。"));
                });
            }
            default -> showHelp(player);
        }
    }

    private void generateAndApply(Player player, CustomSkinSource source) {
        lookups.execute(() -> {
            try {
                PlayerSkin skin = mineSkin.generate(source);
                preferences.save(player.getUsername(), skin);
                cache.put(normalize(player.getUsername()), new CachedSkin(skin,
                        System.currentTimeMillis() + SKIN_CACHE_MILLIS));
                applySkin(player, skin);
                player.sendMessage(Component.text("§a皮肤已更新！"));
            } catch (IOException | InterruptedException | RuntimeException error) {
                if (error instanceof InterruptedException) Thread.currentThread().interrupt();
                player.sendMessage(Component.text("§c皮肤生成失败：" + error.getMessage()));
            }
        });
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
        } catch (RuntimeException error) {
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
            } catch (IOException | InterruptedException | RuntimeException error) {
                if (error instanceof InterruptedException) Thread.currentThread().interrupt();
                created.completeExceptionally(error);
            } catch (Error error) {
                created.completeExceptionally(error);
                throw error;
            } finally {
                pending.remove(key, created);
            }
        });
        return created;
    }

    private PlayerSkin resolve(String username) throws IOException, InterruptedException {
        CustomSkinSource source = config.sourceFor(username);
        if (source != null) {
            PlayerSkin saved = diskCache.read(username, source);
            if (saved != null) return saved;
            try {
                PlayerSkin generated = mineSkin.generate(source);
                diskCache.write(username, source, generated);
                return generated;
            } catch (InterruptedException error) {
                Thread.currentThread().interrupt();
                throw error;
            } catch (IOException | RuntimeException error) {
                System.err.println("[Skins] URL skin failed; falling back to Mojang: " + error);
            }
        }
        return PlayerSkin.fromUsername(username);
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
