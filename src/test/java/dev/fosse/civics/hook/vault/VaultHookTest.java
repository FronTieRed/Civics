package dev.fosse.civics.hook.vault;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URL;
import java.net.URLClassLoader;
import org.junit.jupiter.api.Test;

class VaultHookTest {
    @Test
    void registersOnlyWithTheVaultPluginAndTheVaultUnlockedApi() {
        assertTrue(VaultHook.canRegister(true, true));
        assertFalse(VaultHook.canRegister(true, false), "classic Vault 1.7: plugin enabled, no 2.x API");
        assertFalse(VaultHook.canRegister(false, true));
        assertFalse(VaultHook.canRegister(false, false));
    }

    @Test
    void detectsTheVaultUnlockedApiOnTheClassPath() {
        assertTrue(VaultHook.vault2Present(getClass().getClassLoader()));
    }

    @Test
    void reportsTheApiMissingFromALoaderWithoutIt() throws Exception {
        try (URLClassLoader bare = new URLClassLoader(new URL[0], ClassLoader.getPlatformClassLoader())) {
            assertFalse(VaultHook.vault2Present(bare));
        }
    }
}
