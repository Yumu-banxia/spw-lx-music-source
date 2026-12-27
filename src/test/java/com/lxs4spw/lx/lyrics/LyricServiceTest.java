package com.lxs4spw.lx.lyrics;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

class LyricServiceTest {
    @Test
    void emitsTranslationAsSameTimestampSubtextLine() {
        String merged = LyricService.merge(
                "[00:01.00]main line\n[00:02.50]next line",
                "[00:01.00]translated line\n[00:02.50]next translation");
        assertEquals("[00:01.00]main line\n"
                + "[00:01.00]translated line\n"
                + "[00:02.50]next line\n"
                + "[00:02.50]next translation", merged);
        assertFalse(merged.contains(" / "));
    }
}
