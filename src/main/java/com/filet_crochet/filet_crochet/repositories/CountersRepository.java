package com.filet_crochet.filet_crochet.repositories;

import com.filet_crochet.filet_crochet.dto.CounterDto;
import com.filet_crochet.filet_crochet.dto.CounterHistoryDto;
import com.filet_crochet.filet_crochet.dto.CounterHistoryEntryDto;
import org.bson.Document;
import org.bson.types.ObjectId;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.aggregation.AggregationOperation;
import org.springframework.data.mongodb.core.aggregation.AggregationUpdate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Optional;

/**
 * Row counters, always looked up within one household.
 *
 * <p>Each counter document also holds its {@code history}, oldest first and capped at
 * {@link #HISTORY_MAX} entries. It is never read with the counter: every query here leaves it out,
 * and only {@link #history} reads it. A change to the count or the timer and the history entry that
 * records it are one update pipeline on one document, so the two never disagree, however many
 * devices change the counter at once.
 */
@Repository
public class CountersRepository {
    public static final String COUNTERS_COLLECTION = "COUNTERS";
    /** The most history entries one counter keeps; older ones drop off. */
    public static final int HISTORY_MAX = 500;

    private static final FindAndModifyOptions RETURN_NEW = FindAndModifyOptions.options().returnNew(true);

    private final MongoTemplate mongoTemplate;

    public CountersRepository(MongoTemplate mongoTemplate) {
        this.mongoTemplate = mongoTemplate;
    }

    /** The household's counters, the most recently changed first. */
    public List<CounterDto> findAll(String householdId) {
        var query = withoutHistory(new Query(inHousehold(householdId))).with(Sort.by(Sort.Direction.DESC, "updatedAt"));
        return mongoTemplate.find(query, CounterDto.class, COUNTERS_COLLECTION);
    }

    public Optional<CounterDto> findById(String householdId, ObjectId id) {
        return Optional.ofNullable(mongoTemplate.findOne(withoutHistory(new Query(byIdIn(householdId, id))),
                CounterDto.class, COUNTERS_COLLECTION));
    }

    /** The counter's history, newest first. Empty when the household has no such counter. */
    public Optional<List<CounterHistoryEntryDto>> history(String householdId, ObjectId id) {
        var query = new Query(byIdIn(householdId, id));
        query.fields().include("history");
        var found = mongoTemplate.findOne(query, CounterHistoryDto.class, COUNTERS_COLLECTION);
        if (found == null) {
            return Optional.empty();
        }
        var entries = new ArrayList<>(found.history() == null ? List.of() : found.history());
        Collections.reverse(entries);
        return Optional.of(entries);
    }

    public long countAll(String householdId) {
        return mongoTemplate.count(new Query(inHousehold(householdId)), COUNTERS_COLLECTION);
    }

    public CounterDto create(String householdId, String title) {
        var now = LocalDateTime.now();
        return mongoTemplate.insert(new CounterDto(new ObjectId(), title, 0, now, now, null, 0L, householdId),
                COUNTERS_COLLECTION);
    }

    public Optional<CounterDto> rename(String householdId, ObjectId id, String title) {
        var update = new Update().set("title", title).set("updatedAt", LocalDateTime.now());
        return Optional.ofNullable(mongoTemplate.findAndModify(withoutHistory(new Query(byIdIn(householdId, id))),
                update, RETURN_NEW, CounterDto.class, COUNTERS_COLLECTION));
    }

    /**
     * Adds {@code delta} to the count and records the step, in one atomic update, so taps from
     * several devices all land. A step down only matches a count above zero, so the count never
     * goes negative; at zero it answers the counter unchanged and records nothing. Empty when the
     * household has no such counter.
     */
    public Optional<CounterDto> step(String householdId, ObjectId id, int delta) {
        var criteria = byIdIn(householdId, id);
        if (delta < 0) {
            criteria = criteria.and("count").gte(-delta);
        }
        var now = new Date();
        var to = new Document("$add", List.of("$count", delta));
        var set = new Document("count", to)
                .append("updatedAt", now)
                .append("history", withEntry(new Document("at", now).append("type", "step")
                        .append("delta", delta).append("to", to)));
        var stepped = modify(criteria, set);
        return stepped.isPresent() ? stepped : findById(householdId, id);
    }

    /**
     * Sets the count outright, for a reset or its undo, and records it with the count it had.
     * Setting the count it already has records nothing. Empty when the household has no such counter.
     */
    public Optional<CounterDto> setCount(String householdId, ObjectId id, int count) {
        var now = new Date();
        var entry = new Document("at", now).append("type", "count").append("from", "$count").append("to", count);
        var set = new Document("count", count)
                .append("updatedAt", now)
                .append("history", unlessSame("$count", count, entry));
        return modify(byIdIn(householdId, id), set);
    }

    /**
     * Starts the timer. Starting a running timer changes nothing, so two devices starting it at
     * once start it once. Empty when the household has no such counter.
     */
    public Optional<CounterDto> startTimer(String householdId, ObjectId id) {
        var now = new Date();
        var criteria = byIdIn(householdId, id).and("timerStartedAt").is(null);
        var update = new Update().set("timerStartedAt", now).set("updatedAt", now);
        var started = Optional.ofNullable(mongoTemplate.findAndModify(withoutHistory(new Query(criteria)), update,
                RETURN_NEW, CounterDto.class, COUNTERS_COLLECTION));
        return started.isPresent() ? started : findById(householdId, id);
    }

    /**
     * Stops the timer: adds the session to the total and records it. Stopping a paused timer
     * changes nothing, so a session stopped from two devices at once counts once. Empty when the
     * household has no such counter.
     */
    public Optional<CounterDto> stopTimer(String householdId, ObjectId id) {
        var now = new Date();
        var criteria = byIdIn(householdId, id).and("timerStartedAt").ne(null);
        var session = runningFor(now);
        var set = new Document("totalTimeMs", new Document("$add", List.of(totalTime(), session)))
                .append("timerStartedAt", null)
                .append("updatedAt", now)
                .append("history", withEntry(new Document("at", now).append("type", "timer")
                        .append("startedAt", "$timerStartedAt").append("durationMs", session)));
        var stopped = modify(criteria, set);
        return stopped.isPresent() ? stopped : findById(householdId, id);
    }

    /**
     * Sets the total time outright, for a reset (0) or its undo, and pauses the timer. The total it
     * is recorded as coming from includes a running session. Empty when the household has no such counter.
     */
    public Optional<CounterDto> setTimerTotal(String householdId, ObjectId id, long totalTimeMs) {
        var now = new Date();
        var running = new Document("$cond", List.of(
                new Document("$eq", Arrays.asList(new Document("$ifNull", Arrays.asList("$timerStartedAt", null)), null)),
                0L,
                runningFor(now)));
        var from = new Document("$add", List.of(totalTime(), running));
        var entry = new Document("at", now).append("type", "timer-set").append("from", from).append("to", totalTimeMs);
        var set = new Document("totalTimeMs", totalTimeMs)
                .append("timerStartedAt", null)
                .append("updatedAt", now)
                .append("history", unlessSame(from, totalTimeMs, entry));
        return modify(byIdIn(householdId, id), set);
    }

    public boolean delete(String householdId, ObjectId id) {
        return mongoTemplate.remove(new Query(byIdIn(householdId, id)), COUNTERS_COLLECTION).getDeletedCount() > 0;
    }

    /** Every counter of a household, for the purge after the household is deleted. */
    public long deleteAll(String householdId) {
        return mongoTemplate.remove(new Query(inHousehold(householdId)), COUNTERS_COLLECTION).getDeletedCount();
    }

    /** One {@code $set} pipeline stage on the matching counter; the updated counter, without its history. */
    private Optional<CounterDto> modify(Criteria criteria, Document set) {
        AggregationOperation stage = context -> new Document("$set", set);
        return Optional.ofNullable(mongoTemplate.findAndModify(withoutHistory(new Query(criteria)),
                AggregationUpdate.from(List.of(stage)), RETURN_NEW, CounterDto.class, COUNTERS_COLLECTION));
    }

    /** The history with {@code entry} added at the end, keeping the newest {@link #HISTORY_MAX}. */
    private static Document withEntry(Document entry) {
        var appended = new Document("$concatArrays", List.of(
                new Document("$ifNull", List.of("$history", List.of())), List.of(entry)));
        return new Document("$slice", List.of(appended, -HISTORY_MAX));
    }

    /** The history with {@code entry} added, or as it is when {@code from} already equals {@code to}. */
    private static Document unlessSame(Object from, Object to, Document entry) {
        return new Document("$cond", List.of(new Document("$eq", List.of(from, to)),
                new Document("$ifNull", List.of("$history", List.of())), withEntry(entry)));
    }

    /** The stored total time, 0 on counters made before the timer. */
    private static Document totalTime() {
        return new Document("$ifNull", List.of("$totalTimeMs", 0L));
    }

    /** How long the running timer has run at {@code now}, in ms (never negative). */
    private static Document runningFor(Date now) {
        return new Document("$max", List.of(0L, new Document("$subtract", List.of(now, "$timerStartedAt"))));
    }

    private static Query withoutHistory(Query query) {
        query.fields().exclude("history");
        return query;
    }

    private static Criteria inHousehold(String householdId) {
        return Criteria.where("householdId").is(new ObjectId(householdId));
    }

    private static Criteria byIdIn(String householdId, ObjectId id) {
        return Criteria.where("_id").is(id).and("householdId").is(new ObjectId(householdId));
    }
}
