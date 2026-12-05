# Skins

A Login-Hall-only skin extension for the embedded Minestom lobby used by NekoProxy.

## Scope

- Runs only inside Login-Hall's embedded Minestom server.
- Per-player custom skins from local PNG files or public image URLs take priority.
- Custom images are converted into signed Minecraft texture properties by MineSkin.
- If custom skin generation fails, the extension falls back to the player's official Mojang skin.
- If the account has no official skin, Minestom's normal default skin behavior is preserved.
- Does not change UUIDs, authentication, names, or skins on the normal game backend.
- All Mojang and MineSkin requests run asynchronously, off the lobby login thread.
- Generated custom texture properties are cached on disk for 30 days.
- Official Mojang skin lookups are cached in memory for 6 hours.

## Requirements

- Login-Hall with the lobby extension loader (PR #7)
- Java 25
- Minecraft Java 1.21.11 embedded Minestom lobby

## Build

```bash
gradle clean build
```

Output:

```
build/libs/skins-plugin.jar
```

## Install

Put `skins-plugin.jar` in:

```
plugins/Login-Hall/extensions/skins-plugin.jar
```

Restart NekoProxy. The startup log should contain:

```
[Login-Hall] Enabled extension: cn.mits.skins.SkinsExtension
[Skins] Enabled for Login-Hall lobby only.
```

## Custom skin configuration

On first startup, the plugin creates:

```
plugins/Login-Hall/skins/
├── skins.properties
├── players/
└── cache/
```

Edit `skins.properties`:

```properties
# Optional MineSkin API key. Recommended for higher rate limits.
# Create a key at https://account.mineskin.org/keys
mineskin.api-key=

# Local PNG skin. Put the image in plugins/Login-Hall/skins/players/
skin.MITS_CN=png:players/MITS_CN.png

# Direct HTTP(S) URL to a PNG skin image
skin.Example=url:https://example.com/skins/example.png

# Optional model override: unknown, classic, or slim
skin.Example.variant=slim
```

Player names in `skin.<username>` are case-insensitive. Each configured entry overrides that player's Mojang skin. Remove the entry to return to the official Mojang skin.

### PNG requirements

- PNG format
- 64x64 or legacy 64x32 pixels
- Maximum file size: 2 MiB
- Place local files under `plugins/Login-Hall/skins/`; paths outside this directory are rejected.

### URL requirements

- Publicly accessible HTTP or HTTPS image URL.
- The image must be a Minecraft skin PNG (64x64 or 64x32).
- MineSkin downloads and signs the image; the URL itself is not sent to Minecraft clients.

### MineSkin API

Custom skins need a signed texture property for Minecraft clients. The extension submits local PNG files or image URLs to MineSkin's `POST /v2/queue` endpoint and polls the returned job when generation is not immediate.

An API key is optional, but recommended to avoid the stricter anonymous rate limits. Configure it with `mineskin.api-key`. Do not publish your API key.

MineSkin may be temporarily unavailable or rate-limited. In that case, the extension logs the failure and automatically uses the player's official Mojang skin instead.

Generated custom skin properties are cached in `cache/` for 30 days. Changing a local PNG's contents, the configured source URL, or the model creates a different cache entry. Restart Login-Hall after editing `skins.properties`.

## Logs

```
[Skins] Enabled for Login-Hall lobby only.
[Skins] Custom skin config: plugins/Login-Hall/skins/skins.properties
[Skins] Generated custom skin for MITS_CN
[Skins] Applied skin for MITS_CN
```

This extension is not loaded by ViaProxy's global plugin loader or by NekoGate. It is loaded only from Login-Hall's `extensions/` directory.
