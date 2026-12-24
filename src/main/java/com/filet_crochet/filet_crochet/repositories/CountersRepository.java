package com.filet_crochet.filet_crochet.repositories;

import com.filet_crochet.filet_crochet.dto.CounterDto;
import org.bson.types.ObjectId;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

/** Row counters, always looked up within one household. */
@Repository
public class CountersRepository {
    public static final String COUNTERS_COLLECTION = "COUNTERS";
    private final MongoTemplate mongoTemplate;

    public CountersRepository(MongoTemplate mongoTemplate) {
        this.mongoTemplate = mongoTemplate;
    }

    /** The household's counters, the most recently changed first. */
    public List<CounterDto> findAll(String householdId) {
        var query = new Query(inHousehold(householdId)).with(Sort.by(Sort.Direction.DESC, "updatedAt"));
        return mongoTemplate.find(query, CounterDto.class, COUNTERS_COLLECTION);
    }

    public Optional<CounterDto> findById(String householdId, ObjectId id) {
        return Optional.ofNullable(mongoTemplate.findOne(new Query(byIdIn(householdId, id)), CounterDto.class, COUNTERS_COLLECTION));
    }

    public long countAll(String householdId) {
        return mongoTemplate.count(new Query(inHousehold(householdId)), COUNTERS_COLLECTION);
    }

    public CounterDto create(String householdId, String title) {
        var now = LocalDateTime.now();
        return mongoTemplate.insert(new CounterDto(new ObjectId(), title, 0, now, now, householdId), COUNTERS_COLLECTION);
    }

    public Optional<CounterDto> rename(String householdId, ObjectId id, String title) {
        var update = new Update().set("title", title).set("updatedAt", LocalDateTime.now());
        return Optional.ofNullable(mongoTemplate.findAndModify(new Query(byIdIn(householdId, id)), update,
                FindAndModifyOptions.options().returnNew(true), CounterDto.class, COUNTERS_COLLECTION));
    }

    /**
     * Adds {@code delta} to the count in one atomic update, so taps from several devices all land.
     * A step down only matches a count above zero, so the count never goes negative; at zero it
     * answers the counter unchanged. Empty when the household has no such counter.
     */
    public Optional<CounterDto> step(String householdId, ObjectId id, int delta) {
        var criteria = byIdIn(householdId, id);
        if (delta < 0) {
            criteria = criteria.and("count").gte(-delta);
        }
        var update = new Update().inc("count", delta).set("updatedAt", LocalDateTime.now());
        var stepped = mongoTemplate.findAndModify(new Query(criteria), update,
                FindAndModifyOptions.options().returnNew(true), CounterDto.class, COUNTERS_COLLECTION);
        return stepped != null ? Optional.of(stepped) : findById(householdId, id);
    }

    /** Sets the count outright, for a reset or its undo. Empty when the household has no such counter. */
    public Optional<CounterDto> setCount(String householdId, ObjectId id, int count) {
        var update = new Update().set("count", count).set("updatedAt", LocalDateTime.now());
        return Optional.ofNullable(mongoTemplate.findAndModify(new Query(byIdIn(householdId, id)), update,
                FindAndModifyOptions.options().returnNew(true), CounterDto.class, COUNTERS_COLLECTION));
    }

    public boolean delete(String householdId, ObjectId id) {
        return mongoTemplate.remove(new Query(byIdIn(householdId, id)), COUNTERS_COLLECTION).getDeletedCount() > 0;
    }

    /** Every counter of a household, for the purge after the household is deleted. */
    public long deleteAll(String householdId) {
        return mongoTemplate.remove(new Query(inHousehold(householdId)), COUNTERS_COLLECTION).getDeletedCount();
    }

    private static Criteria inHousehold(String householdId) {
        return Criteria.where("householdId").is(new ObjectId(householdId));
    }

    private static Criteria byIdIn(String householdId, ObjectId id) {
        return Criteria.where("_id").is(id).and("householdId").is(new ObjectId(householdId));
    }
}
