package com.roaderagent.app;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * DPAPI credential storage: encrypted at rest, current-user decryptable, deletable.
 */
class CredentialStoreTest
{
    @TempDir
    Path temporary;

    @Test
    void roundTripWritesOnlyEncryptedBytes() throws Exception
    {
        CredentialStore store = new CredentialStore(temporary);
        store.save("petmodel-cred", "sk-test-secret");
        Path file = Files.list(temporary).findFirst().orElseThrow();
        byte[] encrypted = Files.readAllBytes(file);
        String text = new String(encrypted, java.nio.charset.StandardCharsets.ISO_8859_1);
        assertFalse(text.contains("sk-test-secret"));
        assertEquals("sk-test-secret", store.load("petmodel-cred"));
        assertTrue(store.exists("petmodel-cred"));
        assertTrue(store.delete("petmodel-cred"));
        assertNull(store.load("petmodel-cred"));
    }

    @Test
    void missingAndWrongReferenceReturnNull()
    {
        CredentialStore store = new CredentialStore(temporary);
        assertNull(store.load("absent"));
        assertFalse(store.delete("absent"));
    }
}
