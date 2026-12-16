package com.filet_crochet.filet_crochet.dto;

import com.fasterxml.jackson.annotation.JsonIgnore;
import org.bson.types.ObjectId;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Field;
import org.springframework.data.mongodb.core.mapping.FieldType;
import tools.jackson.databind.annotation.JsonSerialize;
import tools.jackson.databind.ser.std.ToStringSerializer;

import java.time.LocalDateTime;

/**
 * A row counter: a project with a title and a count that never goes below zero. Shared by
 * everyone in the household that owns it.
 */
public record CounterDto(
        @Id
        @JsonSerialize(using = ToStringSerializer.class)
        ObjectId _id,
        String title,
        int count,
        LocalDateTime createdAt,
        LocalDateTime updatedAt,
        // The household that owns the counter, stored as an ObjectId and never sent to the browser.
        @JsonIgnore
        @Field(targetType = FieldType.OBJECT_ID)
        String householdId
) {
}
