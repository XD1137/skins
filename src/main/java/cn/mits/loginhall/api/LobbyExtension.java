package cn.mits.loginhall.api;

/**
 * Extension entry point for plugins that run only inside the embedded Login-Hall
 * Minestom server. Implementations are discovered from JARs in
 * plugins/Login-Hall/extensions using Java ServiceLoader.
 */
public interface LobbyExtension {
    /** Major version of the Login-Hall extension SPI. */
    int API_VERSION = 1;

    /** Minor version; 1 adds an explicit runtime compatibility contract. */
    int API_MINOR_VERSION = 1;

    /** Called after the embedded Minestom server has started. */
    void onEnable() throws Exception;

    /** Called before the embedded Minestom server shuts down. */
    default void onDisable() throws Exception { }
}
