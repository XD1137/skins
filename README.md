# Skins

A Login-Hall-only skin extension for the embedded Minestom lobby used by NekoProxy.

## Scope

- Runs only inside Login-Hall's embedded Minestom server.
- Resolves each player's official Minecraft skin by username through Minestom's Mojang profile lookup.
- Preserves the signed `textures` property, including the official skin model metadata.
- Does not change UUIDs, authentication, names, or skins on the normal game backend.
- Performs profile lookups asynchronously so Mojang requests do not block the lobby login thread.
- Caches successful lookups for 6 hours and missing skins for 10 minutes.
- Applies a cached skin during initial player-list creation. On a first-time lookup, the skin is applied as soon as the Mojang response arrives.

## Requirements

- Login-Hall with the lobby extension loader
- Java 25
- Minecraft Java 1.21.11 embedded Minestom lobby

## Build

```bash
gradle build
```

Output:

```
build/libs/skins-plugin.jar
```

## Install

1. Build or download `skins-plugin.jar`.
2. Put it in:

   ```
   plugins/Login-Hall/extensions/skins-plugin.jar
   ```

3. Restart NekoProxy.

The startup log should contain:

```
[Login-Hall] Enabled extension: cn.mits.skins.SkinsExtension
[Skins] Enabled for Login-Hall lobby only.
```

Skin lookup results are logged with the `[Skins]` prefix.

## Notes

The first visit for a username may briefly show the default skin while the official profile is resolved. Subsequent joins use the in-memory cache and can display the skin in the initial player-list entry. Players without an official Mojang skin keep their normal default appearance.

This extension is not loaded by ViaProxy's global plugin loader or by NekoGate. It is loaded only from Login-Hall's `extensions/` directory.
