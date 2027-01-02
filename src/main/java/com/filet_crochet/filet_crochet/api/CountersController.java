package com.filet_crochet.filet_crochet.api;

import com.filet_crochet.filet_crochet.dto.CounterCountDto;
import com.filet_crochet.filet_crochet.dto.CounterDto;
import com.filet_crochet.filet_crochet.dto.CounterHistoryEntryDto;
import com.filet_crochet.filet_crochet.dto.CounterStepDto;
import com.filet_crochet.filet_crochet.dto.CounterTimerDto;
import com.filet_crochet.filet_crochet.dto.CounterTitleDto;
import com.filet_crochet.filet_crochet.dto.GenericMessageResponseDto;
import com.filet_crochet.filet_crochet.services.CountersService;
import com.filet_crochet.filet_crochet.validators.ValidObjectId;
import com.home.household.CurrentMember;
import com.home.household.HouseholdEvent.Action;
import com.home.household.HouseholdEvents;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import java.util.List;
import java.util.Optional;

/**
 * Row counters: a title, a count and a timer, shared by the household, with a read-only history
 * of what was done to each. Every change is sent to the household's other devices as a
 * {@code counters} event.
 */
@RestController
@RequestMapping("/api/counters")
@Validated
public class CountersController {
    private final CountersService countersService;
    private final HouseholdEvents events;

    public CountersController(CountersService countersService, HouseholdEvents events) {
        this.countersService = countersService;
        this.events = events;
    }

    @GetMapping
    public ResponseEntity<List<CounterDto>> getCounters(CurrentMember member) {
        return ResponseEntity.ok(countersService.getCounters(member.householdId()));
    }

    @GetMapping("/{id}")
    public ResponseEntity<CounterDto> getCounter(
            CurrentMember member, @PathVariable @ValidObjectId(message = "Invalid counter ID") String id) {
        return countersService.getById(member.householdId(), id).map(ResponseEntity::ok)
                .orElse(ResponseEntity.notFound().build());
    }

    @PostMapping
    public ResponseEntity<?> createCounter(CurrentMember member, @Valid @RequestBody CounterTitleDto body) {
        var created = countersService.create(member.householdId(), body.title());
        if (created.isEmpty()) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(new GenericMessageResponseDto(
                    "A household can have at most " + CountersService.MAX_PER_HOUSEHOLD + " counters"));
        }
        var counter = created.get();
        var id = counter._id().toHexString();
        events.publish(member, "counters", Action.CREATED, id);
        var location = ServletUriComponentsBuilder.fromCurrentRequest().path("/{id}").buildAndExpand(id).toUri();
        return ResponseEntity.created(location).body(counter);
    }

    @PatchMapping("/{id}")
    public ResponseEntity<CounterDto> renameCounter(
            CurrentMember member, @PathVariable @ValidObjectId(message = "Invalid counter ID") String id,
            @Valid @RequestBody CounterTitleDto body) {
        return updated(member, id, countersService.rename(member.householdId(), id, body.title()));
    }

    /** Adds 1 or takes 1 away. At zero, a step down answers the counter unchanged. */
    @PostMapping("/{id}/step")
    public ResponseEntity<CounterDto> stepCounter(
            CurrentMember member, @PathVariable @ValidObjectId(message = "Invalid counter ID") String id,
            @Valid @RequestBody CounterStepDto body) {
        return updated(member, id, countersService.step(member.householdId(), id, body.delta()));
    }

    /** Sets the count: 0 resets the counter, and sending the old count back undoes the reset. */
    @PutMapping("/{id}/count")
    public ResponseEntity<CounterDto> setCount(
            CurrentMember member, @PathVariable @ValidObjectId(message = "Invalid counter ID") String id,
            @Valid @RequestBody CounterCountDto body) {
        return updated(member, id, countersService.setCount(member.householdId(), id, body.count()));
    }

    /** Starts the timer; a running timer stays as it is. */
    @PostMapping("/{id}/timer/start")
    public ResponseEntity<CounterDto> startTimer(
            CurrentMember member, @PathVariable @ValidObjectId(message = "Invalid counter ID") String id) {
        return updated(member, id, countersService.startTimer(member.householdId(), id));
    }

    /** Stops the timer and adds the session to the total; a paused timer stays as it is. */
    @PostMapping("/{id}/timer/stop")
    public ResponseEntity<CounterDto> stopTimer(
            CurrentMember member, @PathVariable @ValidObjectId(message = "Invalid counter ID") String id) {
        return updated(member, id, countersService.stopTimer(member.householdId(), id));
    }

    /** Sets the total time and pauses the timer: 0 resets it, and sending the old total back undoes the reset. */
    @PutMapping("/{id}/timer")
    public ResponseEntity<CounterDto> setTimerTotal(
            CurrentMember member, @PathVariable @ValidObjectId(message = "Invalid counter ID") String id,
            @Valid @RequestBody CounterTimerDto body) {
        return updated(member, id, countersService.setTimerTotal(member.householdId(), id, body.totalTimeMs()));
    }

    /** What was done to the counter, newest first. */
    @GetMapping("/{id}/history")
    public ResponseEntity<List<CounterHistoryEntryDto>> getHistory(
            CurrentMember member, @PathVariable @ValidObjectId(message = "Invalid counter ID") String id) {
        return countersService.history(member.householdId(), id).map(ResponseEntity::ok)
                .orElse(ResponseEntity.notFound().build());
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> deleteCounter(
            CurrentMember member, @PathVariable @ValidObjectId(message = "Invalid counter ID") String id) {
        if (!countersService.delete(member.householdId(), id)) {
            return ResponseEntity.notFound().build();
        }
        events.publish(member, "counters", Action.DELETED, id);
        return ResponseEntity.noContent().build();
    }

    /** The changed counter, told to the household's other devices; 404 when there is no such counter. */
    private ResponseEntity<CounterDto> updated(CurrentMember member, String id, Optional<CounterDto> counter) {
        return counter.map(changed -> {
            events.publish(member, "counters", Action.UPDATED, id);
            return ResponseEntity.ok(changed);
        }).orElse(ResponseEntity.notFound().build());
    }
}
