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
