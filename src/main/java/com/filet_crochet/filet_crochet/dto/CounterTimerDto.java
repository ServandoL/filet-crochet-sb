package com.filet_crochet.filet_crochet.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;

/** A total time to set a counter's timer to, in ms: 0 to reset it, or the total it had, to undo a reset. */
public record CounterTimerDto(
        @NotNull(message = "Total time cannot be null")
        @PositiveOrZero(message = "Total time cannot be negative")
        Long totalTimeMs
) {
}
