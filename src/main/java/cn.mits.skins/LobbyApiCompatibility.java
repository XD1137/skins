package cn.mits.skins;

import cn.mits.loginhall.api.LobbyExtension;

/** Runtime compatibility check for the parent-provided Login-Hall extension SPI. */
final class LobbyApiCompatibility {
    private LobbyApiCompatibility() { }

    static void verify() {
        try {
            requireVersion(
                    LobbyExtension.class.getField("API_VERSION").getInt(null),
                    LobbyExtension.class.getField("API_MINOR_VERSION").getInt(null));
        } catch (ReflectiveOperationException error) {
            throw new IllegalStateException("Could not read the runtime Login-Hall extension API version", error);
        }
    }

    static void requireVersion(int major, int minor) {
        if (major != 1 || minor < 1) {
            throw new IllegalStateException("Login-Hall extension API 1.1 or newer is required; found "
                    + major + "." + minor);
        }
    }
}
