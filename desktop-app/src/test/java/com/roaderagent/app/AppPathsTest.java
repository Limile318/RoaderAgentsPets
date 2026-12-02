package com.roaderagent.app;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Path stability: managed bridge and registration locations stay under the per-user data
 * directory and never embed the repository or installation directory.
 */
class AppPathsTest
{
    @TempDir
    Path temp;

    @Test
    void managedHookBridgeLivesUnderTheDataDirectory()
    {
        AppPaths paths = AppPaths.resolve(temp.toString());

        assertEquals(temp.toAbsolutePath().normalize(), paths.dataDirectory());
        assertEquals(temp.resolve("hook-bridge").toAbsolutePath().normalize(),
                paths.hookBridgeDirectory());
        assertEquals(temp.resolve("hook-bridge")
                        .resolve("roaderagent-hook-bridge-all.jar").toAbsolutePath().normalize(),
                paths.managedHookBridgeJar());
    }

    @Test
    void registrationAndCredentialsAlsoStayUnderTheDataDirectory()
    {
        AppPaths paths = AppPaths.resolve(temp.toString());

        assertEquals(temp.resolve("registrations").toAbsolutePath().normalize(),
                paths.registrationDirectory());
        assertEquals(temp.resolve("credentials").toAbsolutePath().normalize(),
                paths.credentialsDirectory());
    }
}
