package com.filet_crochet.filet_crochet.services;

import com.filet_crochet.filet_crochet.dto.CounterDto;
import com.filet_crochet.filet_crochet.dto.CounterHistoryEntryDto;
import com.filet_crochet.filet_crochet.repositories.CountersRepository;
import org.bson.types.ObjectId;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Optional;

/** Row counters, shared by everyone in a household. */
@Service
public class CountersService {
    /** Keeps the list, and what one household can store, bounded. */
    public static final int MAX_PER_HOUSEHOLD = 200;

    private final CountersRepository counters;

    public CountersService(CountersRepository counters) {
        this.counters = counters;
    }

    public List<CounterDto> getCounters(String householdId) {
        return counters.findAll(householdId);
    }

    public Optional<CounterDto> getById(String householdId, String id) {
        return counters.findById(householdId, new ObjectId(id));
    }

    /** A new counter at zero, or empty when the household already has the most it can. */
    public Optional<CounterDto> create(String householdId, String title) {
        if (counters.countAll(householdId) >= MAX_PER_HOUSEHOLD) {
            return Optional.empty();
        }
        return Optional.of(counters.create(householdId, title.trim()));
    }

    public Optional<CounterDto> rename(String householdId, String id, String title) {
        return counters.rename(householdId, new ObjectId(id), title.trim());
    }

    public Optional<CounterDto> step(String householdId, String id, int delta) {
        return counters.step(householdId, new ObjectId(id), delta);
    }

    public Optional<CounterDto> setCount(String householdId, String id, int count) {
        return counters.setCount(householdId, new ObjectId(id), count);
    }

    public Optional<CounterDto> startTimer(String householdId, String id) {
        return counters.startTimer(householdId, new ObjectId(id));
    }

    public Optional<CounterDto> stopTimer(String householdId, String id) {
        return counters.stopTimer(householdId, new ObjectId(id));
    }

    public Optional<CounterDto> setTimerTotal(String householdId, String id, long totalTimeMs) {
        return counters.setTimerTotal(householdId, new ObjectId(id), totalTimeMs);
    }

    /** What was done to the counter, newest first. */
    public Optional<List<CounterHistoryEntryDto>> history(String householdId, String id) {
        return counters.history(householdId, new ObjectId(id));
    }

    public boolean delete(String householdId, String id) {
        return counters.delete(householdId, new ObjectId(id));
    }
}
