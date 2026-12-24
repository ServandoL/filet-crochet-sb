package com.filet_crochet.filet_crochet.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;

/** A count to set a counter to: 0 to reset it, or the count it had before, to undo a reset. */
public record CounterCountDto(
        @NotNull(message = "Count cannot be null")
        @PositiveOrZero(message = "Count cannot be negative")
        Integer count
) {
}
