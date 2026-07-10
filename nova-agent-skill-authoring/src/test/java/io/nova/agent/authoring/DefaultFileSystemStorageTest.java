package io.nova.agent.authoring;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class DefaultFileSystemStorageTest {

    @Test
    void writesSkillMdUnderNameDirectory(@TempDir Path tmp) throws IOException {
        DefaultFileSystemStorage storage = new DefaultFileSystemStorage(tmp);
        Path result = storage.write("refund-flow", "CONTENT");
        assertEquals(tmp.resolve("refund-flow").resolve("SKILL.md"), result);
        assertEquals("CONTENT", Files.readString(result));
    }

    @Test
    void existsReflectsPresence(@TempDir Path tmp) throws IOException {
        DefaultFileSystemStorage storage = new DefaultFileSystemStorage(tmp);
        assertFalse(storage.exists("x"));
        storage.write("x", "y");
        assertTrue(storage.exists("x"));
    }
}
