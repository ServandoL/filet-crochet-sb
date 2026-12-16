package com.filet_crochet.filet_crochet.dto;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotNull;

/** One tap on a counter: +1 or -1. */
public record CounterStepDto(
        @NotNull(message = "Step delta cannot be null")
        Integer delta
) {
    @AssertTrue(message = "Step delta must be 1 or -1")
    public boolean isOneStep() {
        return delta == null || delta == 1 || delta == -1;
    }
}
