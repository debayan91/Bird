package dev.debayan.shared;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;

public class SharedUtilsTest {
    @Test
    public void testGetAppTitle() {
        assertEquals("Perplexity Clone Backend", SharedUtils.getAppTitle());
    }
}
