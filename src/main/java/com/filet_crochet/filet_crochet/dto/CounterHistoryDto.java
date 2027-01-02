package com.filet_crochet.filet_crochet.dto;

import org.bson.types.ObjectId;
import org.springframework.data.annotation.Id;

import java.util.List;

/** A counter's history as stored: oldest first, at most {@code CountersRepository.HISTORY_MAX} entries. */
public record CounterHistoryDto(
        @Id
        ObjectId _id,
        List<CounterHistoryEntryDto> history
) {
}
