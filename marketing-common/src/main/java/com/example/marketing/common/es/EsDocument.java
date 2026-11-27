package com.example.marketing.common.es;

import java.util.Map;

/**
 * One document to index (ADR-0008).
 *
 * @param id      business id, used as {@code _id}
 * @param version external version: when the source was read from MySQL (epoch milliseconds); an older read
 *                never overwrites a newer one
 * @param source  document body made of strings, numbers, booleans, lists and maps only (dates as ISO strings)
 */
public record EsDocument(String id, long version, Map<String, Object> source) {
}
