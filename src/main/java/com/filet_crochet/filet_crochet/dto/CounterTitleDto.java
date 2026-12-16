package com.filet_crochet.filet_crochet.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** A counter's title, to create one or rename it. Stored trimmed. */
public record CounterTitleDto(
        @NotBlank(message = "Counter title cannot be blank")
        @Size(max = CounterTitleDto.MAX_LENGTH, message = "Counter title can be at most 80 characters")
        String title
) {
    public static final int MAX_LENGTH = 80;
}
