# Skins

A Login-Hall-only skin extension for the embedded Minestom lobby used by NekoProxy.

## Features

- `/skin set <player>`: copy the official skin of an existing Minecraft Java account.
- `/skin url <http(s)-url>`: use a publicly accessible Minecraft skin PNG URL.
- `/skin reset`: restore the player's own official Mojang skin.
- Player-selected signed textures are persisted and applied after reconnect.
- URL skins are signed by MineSkin and cached locally.
- If a configured URL skin cannot be generated, the extension falls back to the player's official Mojang skin.
- Runs only in Login-Hall; no normal backend server skin or authentication changes.

## Requirements and build

- Login-Hall with lobby extension loader
- Java 25
- Minecraft Java 1.21.11 embedded Minestom lobby

```bash
gradle clean build
```

Output: `build/libs/skins-plugin.jar`

Install it in `plugins/Login-Hall/extensions/skins-plugin.jar`, then restart NekoProxy.

## Commands

| Command | Description |
|---|---|
| `/skin` | Show help |
| `/skin set <player>` | Copy a player's official Mojang account skin |
| `/skin url <url>` | Apply a publicly accessible HTTP(S) skin PNG |
| `/skin reset` | Clear the saved selection and use own Mojang skin |

## URL and Mojang skins

`/skin url` accepts public HTTP(S) URLs to Minecraft skin PNG files. MineSkin downloads and signs the image; the URL itself is not sent to clients.

`/skin set` fetches the named Minecraft Java profile skin. The target must be a valid official account with an available skin.

`/skin reset` removes the saved override and restores the player's own Mojang skin.

## Configuration

On first startup, `plugins/Login-Hall/skins/skins.properties` is created. Set an optional MineSkin API key to improve rate limits:

```properties
mineskin.api-key=
```

Per-player URL overrides can also be configured in that file:

```properties
skin.Example=url:https://example.com/skin.png
skin.Example.variant=slim
```

Supported variants are `unknown`, `classic`, and `slim`.

## Scope

The extension is loaded only by Login-Hall from `plugins/Login-Hall/extensions/`. It is not loaded by ViaProxy's global plugin loader or NekoGate and does not affect backend game servers.


## Build

Publish the Login-Hall SPI API 1.1.0 artifact to Maven local from the current `Login-Hall` checkout:

```sh
gradle -p ../Login-Hall publishToMavenLocal
```

Then build this extension:

```sh
gradle clean build
```

The extension compiles against `cn.mits:login-hall-api:1.1.0`; the parent Login-Hall classloader supplies the API at runtime, and the API classes are not bundled in this JAR.

