# Skins

A Login-Hall-only skin extension for the embedded Minestom lobby used by NekoProxy.

## Features

- `/skin set <player>`: use a Mojang account's official skin.
- `/skin upimage`: create a one-time browser upload link for a PNG skin.
- `/skin url <http(s)-url>`: use a remote skin PNG.
- `/skin reset`: restore the player's own Mojang skin.
- Player-selected signed textures are persisted and applied after reconnect.
- PNG validation: 64x64 or legacy 64x32, maximum 2 MiB.
- Custom images are signed by MineSkin and cached locally.
- If automatic custom-skin lookup fails, the existing Mojang fallback remains available.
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
| `/skin set <player>` | Copy a player's official Mojang skin |
| `/skin upimage` | Generate a one-time browser upload URL |
| `/skin url <url>` | Apply a publicly accessible HTTP(S) skin PNG |
| `/skin reset` | Clear the saved selection and use own Mojang skin |

## Browser upload setup

On first startup, `plugins/Login-Hall/skins/skins.properties` is created. The web uploader listens on port 25580 by default.

```properties
# Bind address for the upload HTTP server
upload.bind=0.0.0.0
upload.port=25580

# IMPORTANT: Set this to an address players can reach in their browsers.
# Example: http://play.example.com:25580
upload.public-base-url=http://localhost:25580

# MineSkin API key is optional but recommended
mineskin.api-key=
```

Forward the configured upload port to the NekoProxy host if players connect from outside your LAN. Set `upload.public-base-url` to the public hostname/IP and port; do not leave localhost for remote players.

When a player runs `/skin upimage`, the plugin prints a random, one-time URL that expires after 10 minutes. The browser accepts a PNG up to 2 MiB. The server validates the image dimensions before requesting a signed texture from MineSkin. A successful upload is saved under `plugins/Login-Hall/skins/preferences/` and applied in the lobby.

The upload token is random and single-use. Treat the URL as a password: anyone holding it can upload a skin for that player until it expires or is used.

## URL and Mojang skins

`/skin url` accepts public HTTP(S) URLs to Minecraft skin PNG files. MineSkin downloads and signs the image; the URL itself is not sent to clients.

`/skin set` fetches the named Mojang profile skin. `/skin reset` removes the saved override and restores the player's own Mojang skin.

## Scope

The extension is loaded only by Login-Hall from `plugins/Login-Hall/extensions/`. It is not loaded by ViaProxy's global plugin loader or NekoGate and does not affect backend game servers.
