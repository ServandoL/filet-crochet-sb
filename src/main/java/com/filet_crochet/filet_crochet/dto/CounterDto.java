package com.filet_crochet.filet_crochet.dto;

import com.fasterxml.jackson.annotation.JsonIgnore;
import org.bson.types.ObjectId;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Field;
import org.springframework.data.mongodb.core.mapping.FieldType;
import tools.jackson.databind.annotation.JsonSerialize;
import tools.jackson.databind.ser.std.ToStringSerializer;

import java.time.Instant;
import java.time.LocalDateTime;

/**
 * A row counter: a project with a title, a count that never goes below zero, and a timer for the
 * time spent on it. Shared by everyone in the household that owns it. Its history is stored on the
 * same document but never sent with it; see {@link CounterHistoryDto}.
 *
 * @param timerStartedAt when the running timer was started, or null while it is paused
 * @param totalTimeMs    the time of every finished timer session, in ms (0 for counters made before the timer)
 */
public record CounterDto(
        @Id
        @JsonSerialize(using = ToStringSerializer.class)
        ObjectId _id,
        String title,
        int count,
        LocalDateTime createdAt,
        LocalDateTime updatedAt,
        Instant timerStartedAt,
        Long totalTimeMs,
        // The household that owns the counter, stored as an ObjectId and never sent to the browser.
        @JsonIgnore
        @Field(targetType = FieldType.OBJECT_ID)
        String householdId
) {
    public CounterDto {
        if (totalTimeMs == null) {
            totalTimeMs = 0L;
        }
    }
}
