package com.fullaicontr;

import org.junit.Test;
import java.util.Arrays;
import static org.junit.Assert.assertEquals;

public class EditorFavoritesTest {
    @Test public void togglesFavoritesAndKeepsBoundedUniqueEntries() {
        assertEquals(Arrays.asList("b"),
                EditorFavorites.toggle(Arrays.asList("a", "b", "b", null), "a", 3));
        assertEquals(Arrays.asList("c", "a"),
                EditorFavorites.toggle(Arrays.asList("a", "b"), "c", 2));
    }

    @Test public void doesNotExceedFavoriteLimit() {
        assertEquals(Arrays.asList("b"),
                EditorFavorites.toggle(Arrays.asList("a"), "b", 1));
        assertEquals(Arrays.asList("d", "a"),
                EditorFavorites.toggle(Arrays.asList("a", "b", "c"), "d", 2));
    }
}
