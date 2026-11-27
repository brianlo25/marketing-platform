package com.example.marketing.common.api;

import java.util.List;

/**
 * Cursor pagination result for large data sets; {@code nextCursor == null} means there is no next page.
 */
public record CursorPage<T>(List<T> items, String nextCursor) {

    public CursorPage {
        items = items == null ? List.of() : List.copyOf(items);
    }

    public boolean hasNext() {
        return nextCursor != null;
    }
}
