package cn.mits.skins;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class LobbyApiCompatibilityTest {
    @Test
    void acceptsCurrentAndNewerMinorVersions() {
        assertDoesNotThrow(() -> LobbyApiCompatibility.requireVersion(1, 1));
        assertDoesNotThrow(() -> LobbyApiCompatibility.requireVersion(1, 2));
    }

    @Test
    void rejectsOlderOrIncompatibleMajorVersions() {
        assertThrows(IllegalStateException.class, () -> LobbyApiCompatibility.requireVersion(1, 0));
        assertThrows(IllegalStateException.class, () -> LobbyApiCompatibility.requireVersion(2, 0));
    }
}
