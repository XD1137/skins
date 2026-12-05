package cn.mits.loginhall.api;

/**
 * Compile-time copy of the Login-Hall extension SPI.
 * At runtime the Login-Hall parent classloader provides the canonical class.
 */
public interface LobbyExtension {
    void onEnable() throws Exception;
    default void onDisable() throws Exception { }
}
