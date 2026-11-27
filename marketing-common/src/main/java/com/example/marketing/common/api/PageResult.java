package com.example.marketing.common.api;

import java.util.List;
import java.util.function.Function;

/**
 * Page-number pagination result used by admin list APIs. {@code page} starts from 1.
 */
public record PageResult<T>(List<T> items, int total, int page, int size) {

    public PageResult {
        items = items == null ? List.of() : List.copyOf(items);
    }

    public static <T> PageResult<T> empty(int page, int size) {
        return new PageResult<>(List.of(), 0, page, size);
    }

    public <R> PageResult<R> map(Function<? super T, ? extends R> mapper) {
        return new PageResult<>(items.stream().<R>map(mapper).toList(), total, page, size);
    }
}
