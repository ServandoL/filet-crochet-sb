package com.filet_crochet.filet_crochet.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.Instant;

/**
 * One thing done to a counter, kept so the household can look back at what they did. Which fields
 * are set depends on {@code type}:
 * <ul>
 *   <li>{@code step}: {@code delta} (1 or -1) and the count it led {@code to}</li>
 *   <li>{@code count}: the count set outright, {@code from} and {@code to} (a reset, or its undo)</li>
 *   <li>{@code timer}: a timed session, from {@code startedAt}, {@code durationMs} long</li>
 *   <li>{@code timer-set}: the total time set outright in ms, {@code from} and {@code to} (a reset, or its undo)</li>
 * </ul>
 * Entries are written by the update pipelines in {@code CountersRepository}.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record CounterHistoryEntryDto(
        Instant at,
        String type,
        Integer delta,
        Long from,
        Long to,
        Instant startedAt,
        Long durationMs
) {
}
