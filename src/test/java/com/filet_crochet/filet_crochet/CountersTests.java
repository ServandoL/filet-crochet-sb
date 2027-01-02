package com.filet_crochet.filet_crochet;

import com.filet_crochet.filet_crochet.services.CountersService;
import com.filet_crochet.filet_crochet.services.CrochetPurger;
import com.home.household.HouseholdFilter;
import com.jayway.jsonpath.JsonPath;
import com.mongodb.client.MongoClient;
import org.bson.Document;
import org.bson.types.ObjectId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.endsWith;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.nullValue;
import static org.hamcrest.Matchers.empty;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Against a real MongoDB: row counters, shared within a household and invisible outside it. */
@SpringBootTest(properties = {"MONGO_DATABASE=CROCHET", "household.database=HOUSEHOLD",
        "access.team-domain=test.cloudflareaccess.com", "access.aud=test-aud"})
@AutoConfigureMockMvc
class CountersTests {

    @DynamicPropertySource
    static void mongo(DynamicPropertyRegistry registry) {
        String mongo = Sandbox.freshMongo();
        registry.add("MONGO_APP_URL", () -> mongo);
    }

    static final String SAM = "sam@example.com";
    static final String ALEX = "alex@example.com";
    static final String KIM = "kim@example.com";

    @Autowired
    MockMvc mvc;

    @Autowired
    MongoClient client;

    @Autowired
    MongoTemplate mongo;

    @Autowired
    CountersService counters;

    @Autowired
    CrochetPurger purger;

    String samHome;
    String kimHome;

    @BeforeEach
    void households() {
        client.getDatabase("HOUSEHOLD").getCollection("households").deleteMany(new Document());
        for (String collection : mongo.getCollectionNames()) {
            mongo.getCollection(collection).deleteMany(new Document());
        }
        samHome = household(SAM, ALEX);
        kimHome = household(KIM);
    }

    @Test
    void aCounterStartsAtZeroAndIsSharedWithTheHousehold() throws Exception {
        String scarf = id(create(SAM, samHome, "  Scarf  ").andExpect(status().isCreated())
                .andExpect(jsonPath("$.title").value("Scarf"))
                .andExpect(jsonPath("$.count").value(0))
                .andExpect(jsonPath("$.householdId").doesNotExist()));

        // Alex is in Sam's household: same counter, same count.
        step(ALEX, samHome, scarf, 1).andExpect(status().isOk()).andExpect(jsonPath("$.count").value(1));
        mvc.perform(get("/api/counters/" + scarf).with(as(SAM, samHome)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.count").value(1));

        Document stored = mongo.getCollection("COUNTERS").find().first();
        assertThat(stored.getObjectId("householdId")).isEqualTo(new ObjectId(samHome));
        assertThat(stored.getString("title")).isEqualTo("Scarf");
    }

    @Test
    void theListShowsTheMostRecentlyChangedFirst() throws Exception {
        String scarf = id(create(SAM, samHome, "Scarf"));
        Thread.sleep(10);
        id(create(SAM, samHome, "Hat"));
        list(SAM, samHome).andExpect(jsonPath("$[*].title", contains("Hat", "Scarf")));

        Thread.sleep(10);
        step(SAM, samHome, scarf, 1);
        list(SAM, samHome).andExpect(jsonPath("$[*].title", contains("Scarf", "Hat")));
    }

    @Test
    void renameAndDelete() throws Exception {
        String scarf = id(create(SAM, samHome, "Scarf"));
        mvc.perform(json(patch("/api/counters/" + scarf), "{\"title\":\"Blue scarf\"}").with(as(SAM, samHome)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.title").value("Blue scarf"));

        mvc.perform(json(delete("/api/counters/" + scarf), null).with(as(SAM, samHome))).andExpect(status().isNoContent());
        list(SAM, samHome).andExpect(jsonPath("$", empty()));
        mvc.perform(json(delete("/api/counters/" + scarf), null).with(as(SAM, samHome))).andExpect(status().isNotFound());
    }

    @Test
    void stepsGoUpAndDownButNeverBelowZero() throws Exception {
        String scarf = id(create(SAM, samHome, "Scarf"));
        step(SAM, samHome, scarf, 1).andExpect(jsonPath("$.count").value(1));
        step(SAM, samHome, scarf, 1).andExpect(jsonPath("$.count").value(2));
        step(SAM, samHome, scarf, -1).andExpect(jsonPath("$.count").value(1));
        step(SAM, samHome, scarf, -1).andExpect(jsonPath("$.count").value(0));
        step(SAM, samHome, scarf, -1).andExpect(status().isOk()).andExpect(jsonPath("$.count").value(0));
    }

    @Test
    void aResetCanBeUndoneBySettingTheOldCountBack() throws Exception {
        String scarf = id(create(SAM, samHome, "Scarf"));
        step(SAM, samHome, scarf, 1);
        step(SAM, samHome, scarf, 1);
        step(SAM, samHome, scarf, 1);

        setCount(SAM, samHome, scarf, 0).andExpect(status().isOk()).andExpect(jsonPath("$.count").value(0));
        setCount(SAM, samHome, scarf, 3).andExpect(status().isOk()).andExpect(jsonPath("$.count").value(3));
        step(ALEX, samHome, scarf, 1).andExpect(jsonPath("$.count").value(4));
    }

    @Test
    void tapsFromManyDevicesAtOnceAllLand() throws Exception {
        String scarf = id(create(SAM, samHome, "Scarf"));
        List<Callable<Object>> taps = new ArrayList<>();
        IntStream.range(0, 50).forEach(i -> taps.add(() -> counters.step(samHome, scarf, 1)));
        try (var pool = Executors.newFixedThreadPool(10)) {
            for (var tap : pool.invokeAll(taps)) {
                tap.get();
            }
        }
        assertThat(counters.getById(samHome, scarf).orElseThrow().count()).isEqualTo(50);

        // Two devices both taking one away at 1: one lands, and the count stops at 0.
        mongo.getCollection("COUNTERS").updateOne(new Document("_id", new ObjectId(scarf)),
                new Document("$set", new Document("count", 1)));
        List<Callable<Object>> undos = new ArrayList<>();
        IntStream.range(0, 10).forEach(i -> undos.add(() -> counters.step(samHome, scarf, -1)));
        try (var pool = Executors.newFixedThreadPool(10)) {
            for (var undo : pool.invokeAll(undos)) {
                undo.get();
            }
        }
        assertThat(counters.getById(samHome, scarf).orElseThrow().count()).isZero();
    }

    @Test
    void anotherHouseholdsCounterCantBeSeenOrChanged() throws Exception {
        String scarf = id(create(SAM, samHome, "Scarf"));

        list(KIM, kimHome).andExpect(jsonPath("$", empty()));
        mvc.perform(get("/api/counters/" + scarf).with(as(KIM, kimHome))).andExpect(status().isNotFound());
        mvc.perform(json(patch("/api/counters/" + scarf), "{\"title\":\"Mine\"}").with(as(KIM, kimHome)))
                .andExpect(status().isNotFound());
        step(KIM, kimHome, scarf, 1).andExpect(status().isNotFound());
        setCount(KIM, kimHome, scarf, 5).andExpect(status().isNotFound());
        mvc.perform(json(delete("/api/counters/" + scarf), null).with(as(KIM, kimHome))).andExpect(status().isNotFound());

        mvc.perform(get("/api/counters/" + scarf).with(as(SAM, samHome)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.title").value("Scarf"))
                .andExpect(jsonPath("$.count").value(0));
    }

    @Test
    void someoneOutsideTheHouseholdIsRefused() throws Exception {
        list(KIM, samHome).andExpect(status().isForbidden());
    }

    @Test
    void badInputIsRefused() throws Exception {
        create(SAM, samHome, "   ").andExpect(status().isBadRequest());
        create(SAM, samHome, "x".repeat(81)).andExpect(status().isBadRequest());
        create(SAM, samHome, "x".repeat(80)).andExpect(status().isCreated());
        mvc.perform(json(post("/api/counters"), "{}").with(as(SAM, samHome))).andExpect(status().isBadRequest());

        String scarf = id(create(SAM, samHome, "Scarf"));
        step(SAM, samHome, scarf, 2).andExpect(status().isBadRequest());
        step(SAM, samHome, scarf, 0).andExpect(status().isBadRequest());
        mvc.perform(json(post("/api/counters/" + scarf + "/step"), "{}").with(as(SAM, samHome)))
                .andExpect(status().isBadRequest());
        setCount(SAM, samHome, scarf, -1).andExpect(status().isBadRequest());
        mvc.perform(json(put("/api/counters/" + scarf + "/count"), "{}").with(as(SAM, samHome)))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/counters/not-an-id").with(as(SAM, samHome))).andExpect(status().isBadRequest());
        mvc.perform(get("/api/counters/" + scarf).with(as(SAM, samHome))).andExpect(jsonPath("$.count").value(0));
    }

    @Test
    void aHouseholdCanHaveAtMost200Counters() throws Exception {
        List<Document> full = new ArrayList<>();
        for (int i = 0; i < CountersService.MAX_PER_HOUSEHOLD; i++) {
            full.add(new Document("title", "Counter " + i).append("count", 0)
                    .append("householdId", new ObjectId(samHome)).append("updatedAt", new Date()));
        }
        mongo.getCollection("COUNTERS").insertMany(full);

        create(SAM, samHome, "One more").andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("A household can have at most 200 counters"));
        create(KIM, kimHome, "Kim's first").andExpect(status().isCreated());
    }

    @Test
    void thePurgeDeletesOneHouseholdsCountersOnly() throws Exception {
        create(SAM, samHome, "Scarf");
        create(SAM, samHome, "Hat");
        create(KIM, kimHome, "Mittens");

        assertThat(purger.purge(samHome)).isEqualTo(2);
        assertThat(purger.purge(samHome)).isZero();
        list(SAM, samHome).andExpect(jsonPath("$", empty()));
        list(KIM, kimHome).andExpect(jsonPath("$[*].title", contains("Mittens")));
    }

    @Test
    void everyChangeTellsTheHouseholdsOtherDevices() throws Exception {
        MvcResult samsStream = mvc.perform(get("/api/v1/events").with(as(SAM, samHome)))
                .andExpect(request().asyncStarted()).andReturn();
        MvcResult kimsStream = mvc.perform(get("/api/v1/events").with(as(KIM, kimHome)))
                .andExpect(request().asyncStarted()).andReturn();

        String scarf = id(create(SAM, samHome, "Scarf"));
        step(SAM, samHome, scarf, 1).andExpect(status().isOk());
        setCount(SAM, samHome, scarf, 0).andExpect(status().isOk());
        mvc.perform(json(delete("/api/counters/" + scarf), null).with(as(SAM, samHome))).andExpect(status().isNoContent());

        assertThat(sse(samsStream))
                .contains("data:{\"resource\":\"counters\",\"action\":\"created\",\"id\":\"" + scarf + "\"}")
                .contains("data:{\"resource\":\"counters\",\"action\":\"updated\",\"id\":\"" + scarf + "\"}")
                .contains("data:{\"resource\":\"counters\",\"action\":\"deleted\",\"id\":\"" + scarf + "\"}");
        assertThat(sse(kimsStream)).doesNotContain("event:change");
    }

    @Test
    void theHistoryRecordsStepsAndCountChangesNewestFirst() throws Exception {
        String scarf = id(create(SAM, samHome, "Scarf"));
        step(SAM, samHome, scarf, 1);
        step(ALEX, samHome, scarf, 1);
        step(SAM, samHome, scarf, -1);
        setCount(SAM, samHome, scarf, 0);
        setCount(SAM, samHome, scarf, 0);    // already 0: nothing to record
        step(SAM, samHome, scarf, -1);       // stays at 0: nothing to record
        setCount(SAM, samHome, scarf, 1);    // the undo

        history(SAM, samHome, scarf).andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(5)))
                .andExpect(jsonPath("$[*].type", contains("count", "count", "step", "step", "step")))
                .andExpect(jsonPath("$[0].from").value(0)).andExpect(jsonPath("$[0].to").value(1))
                .andExpect(jsonPath("$[1].from").value(1)).andExpect(jsonPath("$[1].to").value(0))
                .andExpect(jsonPath("$[2].delta").value(-1)).andExpect(jsonPath("$[2].to").value(1))
                .andExpect(jsonPath("$[3].delta").value(1)).andExpect(jsonPath("$[3].to").value(2))
                .andExpect(jsonPath("$[4].delta").value(1)).andExpect(jsonPath("$[4].to").value(1))
                .andExpect(jsonPath("$[0].at", endsWith("Z")))
                .andExpect(jsonPath("$[4].from").doesNotExist());

        // The history never comes with the counter itself.
        mvc.perform(get("/api/counters/" + scarf).with(as(SAM, samHome))).andExpect(jsonPath("$.history").doesNotExist());
        list(SAM, samHome).andExpect(jsonPath("$[0].history").doesNotExist());
        step(SAM, samHome, scarf, 1).andExpect(jsonPath("$.history").doesNotExist());
    }

    @Test
    void theHistoryKeepsTheNewest500Entries() throws Exception {
        String scarf = id(create(SAM, samHome, "Scarf"));
        List<Document> old = new ArrayList<>();
        for (int i = 0; i < 500; i++) {
            old.add(new Document("at", new Date()).append("type", "step").append("delta", 1).append("to", (long) i));
        }
        mongo.getCollection("COUNTERS").updateOne(new Document("_id", new ObjectId(scarf)),
                new Document("$set", new Document("history", old)));

        step(SAM, samHome, scarf, 1);
        history(SAM, samHome, scarf)
                .andExpect(jsonPath("$", hasSize(500)))
                .andExpect(jsonPath("$[0].to").value(1))
                .andExpect(jsonPath("$[499].to").value(1));  // the oldest, to 0, is gone
    }

    @Test
    void theTimerAddsEachSessionToTheTotalOnce() throws Exception {
        String scarf = id(create(SAM, samHome, "Scarf"));
        mvc.perform(get("/api/counters/" + scarf).with(as(SAM, samHome)))
                .andExpect(jsonPath("$.totalTimeMs").value(0))
                .andExpect(jsonPath("$.timerStartedAt").value(nullValue()));

        String startedAt = JsonPath.read(timer(SAM, samHome, scarf, "start").andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(), "$.timerStartedAt");
        assertThat(startedAt).endsWith("Z");
        // Starting again, from another device, keeps the first start.
        timer(ALEX, samHome, scarf, "start").andExpect(jsonPath("$.timerStartedAt").value(startedAt));

        Thread.sleep(50);
        String stopped = timer(SAM, samHome, scarf, "stop").andExpect(status().isOk())
                .andExpect(jsonPath("$.timerStartedAt").value(nullValue()))
                .andReturn().getResponse().getContentAsString();
        long total = ((Number) JsonPath.read(stopped, "$.totalTimeMs")).longValue();
        assertThat(total).isGreaterThanOrEqualTo(50);
        timer(ALEX, samHome, scarf, "stop").andExpect(jsonPath("$.totalTimeMs").value(total));

        history(SAM, samHome, scarf)
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].type").value("timer"))
                .andExpect(jsonPath("$[0].startedAt").value(startedAt))
                .andExpect(jsonPath("$[0].durationMs").value(total));
    }

    @Test
    void aSessionStoppedFromManyDevicesAtOnceCountsOnce() throws Exception {
        String scarf = id(create(SAM, samHome, "Scarf"));
        mongo.getCollection("COUNTERS").updateOne(new Document("_id", new ObjectId(scarf)), new Document("$set",
                new Document("timerStartedAt", new Date(System.currentTimeMillis() - 60_000)).append("totalTimeMs", 1_000L)));

        List<Callable<Object>> stops = new ArrayList<>();
        IntStream.range(0, 10).forEach(i -> stops.add(() -> counters.stopTimer(samHome, scarf)));
        try (var pool = Executors.newFixedThreadPool(10)) {
            for (var stop : pool.invokeAll(stops)) {
                stop.get();
            }
        }
        var counter = counters.getById(samHome, scarf).orElseThrow();
        assertThat(counter.timerStartedAt()).isNull();
        assertThat(counter.totalTimeMs()).isBetween(61_000L, 71_000L);
        history(SAM, samHome, scarf).andExpect(jsonPath("$", hasSize(1)));
    }

    @Test
    void aTimerResetCanBeUndoneBySettingTheOldTotalBack() throws Exception {
        String scarf = id(create(SAM, samHome, "Scarf"));
        mongo.getCollection("COUNTERS").updateOne(new Document("_id", new ObjectId(scarf)),
                new Document("$set", new Document("totalTimeMs", 3_600_000L)));

        setTimer(SAM, samHome, scarf, 0).andExpect(status().isOk())
                .andExpect(jsonPath("$.totalTimeMs").value(0));
        setTimer(SAM, samHome, scarf, 3_600_000L).andExpect(jsonPath("$.totalTimeMs").value(3_600_000));
        history(SAM, samHome, scarf)
                .andExpect(jsonPath("$[*].type", contains("timer-set", "timer-set")))
                .andExpect(jsonPath("$[0].from").value(0)).andExpect(jsonPath("$[0].to").value(3_600_000))
                .andExpect(jsonPath("$[1].from").value(3_600_000)).andExpect(jsonPath("$[1].to").value(0));

        // A reset while the timer runs pauses it, and counts the running session in what it was.
        mongo.getCollection("COUNTERS").updateOne(new Document("_id", new ObjectId(scarf)),
                new Document("$set", new Document("timerStartedAt", new Date(System.currentTimeMillis() - 60_000))));
        setTimer(SAM, samHome, scarf, 0).andExpect(jsonPath("$.timerStartedAt").value(nullValue()))
                .andExpect(jsonPath("$.totalTimeMs").value(0));
        String latest = history(SAM, samHome, scarf).andReturn().getResponse().getContentAsString();
        assertThat(((Number) JsonPath.read(latest, "$[0].from")).longValue()).isBetween(3_660_000L, 3_670_000L);
    }

    @Test
    void resettingTheCountLeavesTheTimerAndHistoryAlone() throws Exception {
        String scarf = id(create(SAM, samHome, "Scarf"));
        mongo.getCollection("COUNTERS").updateOne(new Document("_id", new ObjectId(scarf)),
                new Document("$set", new Document("totalTimeMs", 5_000L)));
        step(SAM, samHome, scarf, 1);
        setCount(SAM, samHome, scarf, 0).andExpect(jsonPath("$.totalTimeMs").value(5_000));
        history(SAM, samHome, scarf).andExpect(jsonPath("$", hasSize(2)));
    }

    @Test
    void aCounterFromBeforeTheTimerStartsAtNoTime() throws Exception {
        var legacy = new ObjectId();
        mongo.getCollection("COUNTERS").insertOne(new Document("_id", legacy).append("title", "Old scarf")
                .append("count", 7).append("householdId", new ObjectId(samHome)).append("updatedAt", new Date()));
        String id = legacy.toHexString();

        mvc.perform(get("/api/counters/" + id).with(as(SAM, samHome)))
                .andExpect(jsonPath("$.totalTimeMs").value(0))
                .andExpect(jsonPath("$.timerStartedAt").value(nullValue()));
        history(SAM, samHome, id).andExpect(status().isOk()).andExpect(jsonPath("$", empty()));
        timer(SAM, samHome, id, "start").andExpect(jsonPath("$.timerStartedAt").isNotEmpty());
        timer(SAM, samHome, id, "stop").andExpect(jsonPath("$.timerStartedAt").value(nullValue()));
        step(SAM, samHome, id, 1).andExpect(jsonPath("$.count").value(8));
    }

    @Test
    void anotherHouseholdsTimerAndHistoryCantBeSeenOrChanged() throws Exception {
        String scarf = id(create(SAM, samHome, "Scarf"));
        step(SAM, samHome, scarf, 1);

        history(KIM, kimHome, scarf).andExpect(status().isNotFound());
        timer(KIM, kimHome, scarf, "start").andExpect(status().isNotFound());
        timer(KIM, kimHome, scarf, "stop").andExpect(status().isNotFound());
        setTimer(KIM, kimHome, scarf, 0).andExpect(status().isNotFound());

        mvc.perform(get("/api/counters/" + scarf).with(as(SAM, samHome)))
                .andExpect(jsonPath("$.timerStartedAt").value(nullValue()));
        history(SAM, samHome, scarf).andExpect(jsonPath("$", hasSize(1)));
    }

    @Test
    void badTimerInputIsRefused() throws Exception {
        String scarf = id(create(SAM, samHome, "Scarf"));
        setTimer(SAM, samHome, scarf, -1).andExpect(status().isBadRequest());
        mvc.perform(json(put("/api/counters/" + scarf + "/timer"), "{}").with(as(SAM, samHome)))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/counters/not-an-id/history").with(as(SAM, samHome))).andExpect(status().isBadRequest());
        timer(SAM, samHome, "not-an-id", "start").andExpect(status().isBadRequest());
    }

    @Test
    void timerChangesTellTheHouseholdsOtherDevices() throws Exception {
        String scarf = id(create(SAM, samHome, "Scarf"));
        MvcResult stream = mvc.perform(get("/api/v1/events").with(as(SAM, samHome)))
                .andExpect(request().asyncStarted()).andReturn();
        timer(SAM, samHome, scarf, "start").andExpect(status().isOk());
        timer(SAM, samHome, scarf, "stop").andExpect(status().isOk());
        setTimer(SAM, samHome, scarf, 0).andExpect(status().isOk());

        String updated = "data:{\"resource\":\"counters\",\"action\":\"updated\",\"id\":\"" + scarf + "\"}";
        assertThat(sse(stream).split(java.util.regex.Pattern.quote(updated), -1)).hasSize(4);
    }

    private ResultActions create(String email, String household, String title) throws Exception {
        return mvc.perform(json(post("/api/counters"), "{\"title\":\"" + title + "\"}").with(as(email, household)));
    }

    private ResultActions list(String email, String household) throws Exception {
        return mvc.perform(get("/api/counters").with(as(email, household)));
    }

    private ResultActions step(String email, String household, String id, int delta) throws Exception {
        return mvc.perform(json(post("/api/counters/" + id + "/step"), "{\"delta\":" + delta + "}")
                .with(as(email, household)));
    }

    private ResultActions setCount(String email, String household, String id, int count) throws Exception {
        return mvc.perform(json(put("/api/counters/" + id + "/count"), "{\"count\":" + count + "}")
                .with(as(email, household)));
    }

    private ResultActions history(String email, String household, String id) throws Exception {
        return mvc.perform(get("/api/counters/" + id + "/history").with(as(email, household)));
    }

    private ResultActions timer(String email, String household, String id, String action) throws Exception {
        return mvc.perform(json(post("/api/counters/" + id + "/timer/" + action), null).with(as(email, household)));
    }

    private ResultActions setTimer(String email, String household, String id, long totalTimeMs) throws Exception {
        return mvc.perform(json(put("/api/counters/" + id + "/timer"), "{\"totalTimeMs\":" + totalTimeMs + "}")
                .with(as(email, household)));
    }

    private static String id(ResultActions created) throws Exception {
        return JsonPath.read(created.andReturn().getResponse().getContentAsString(), "$._id");
    }

    private static RequestPostProcessor as(String email, String household) {
        var token = jwt().jwt(j -> j.claim("email", email));
        return request -> {
            request.addHeader(HouseholdFilter.HEADER, household);
            return token.postProcessRequest(request);
        };
    }

    private static MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder request, String body) {
        var withHeader = request.header("Sec-Fetch-Site", "same-origin");
        return body == null ? withHeader : withHeader.contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private String household(String... emails) {
        ObjectId id = new ObjectId();
        List<Document> members = new ArrayList<>();
        for (String email : emails) {
            members.add(new Document("email", email).append("role", members.isEmpty() ? "ADMIN" : "MEMBER"));
        }
        client.getDatabase("HOUSEHOLD").getCollection("households").insertOne(new Document("_id", id)
                .append("name", "Home")
                .append("members", members)
                .append("deletedAt", null));
        return id.toHexString();
    }

    /** The event stream as the SSE spec reads it (see HouseholdScopingTests). */
    private static String sse(MvcResult stream) throws Exception {
        return stream.getResponse().getContentAsString().replaceAll("(?m)^(\\w+): ", "$1:");
    }
}
