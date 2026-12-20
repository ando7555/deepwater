package com.deepwater.story;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * "Your story" end to end with no AI keys: the platform story API, the consent checks in Amber, Harbor and Savour
 * (no consent = nothing reaches that product), Echo story lessons in every language, and the owner's Story pulse.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureTestRestTemplate
@TestPropertySource(properties = "deepwater.workspace.owner-email=story-owner@deepwater.test")
class StoryApiTest {
    private static final String STORY = "I moved to Copenhagen last year and I work as a java developer. "
            + "My dream is to start my own company. Next month is my graduation and I want to look elegant.";
    private static final String STORIES = "/api/v1/stories";

    @Autowired
    TestRestTemplate http;

    @Autowired
    JdbcTemplate db;

    @Autowired
    ObjectMapper json;

    @Test
    void storiesAreReadByRulesAndBelongOnlyToTheirAuthor() {
        assertThat(send(HttpMethod.GET, STORIES, "not-a-token", null)
                        .getStatusCode()
                        .value())
                .isEqualTo(401);
        String token = register();
        JsonNode reader = ok(send(HttpMethod.GET, STORIES + "/reader", token, null));
        assertThat(reader.get("aiAvailable").asBoolean()).isFalse();

        assertThat(send(HttpMethod.POST, STORIES, token, Map.of("text", "too short"))
                        .getStatusCode()
                        .value())
                .isEqualTo(400);
        // Asking for AI where none is configured falls back to the rule reader.
        JsonNode story = created(token, Map.of("text", STORY, "sourceLanguage", "en", "useAi", true));
        assertThat(story.get("readBy").asString()).isEqualTo("RULES");
        assertThat(story.at("/signals/lifeEvent").asString()).isEqualTo("MOVED_COUNTRY");
        assertThat(story.at("/signals/occasion").asString()).isEqualTo("GRADUATION");
        assertThat(story.at("/signals/profession").asString()).isEqualTo("software developer");
        assertThat(story.at("/signals/traits").toString()).contains("ambition");
        assertThat(story.get("consents").toString()).doesNotContain("true");

        String id = story.get("id").asString();
        String stranger = register();
        assertThat(ok(send(HttpMethod.GET, STORIES, stranger, null)).size()).isZero();
        assertThat(send(HttpMethod.DELETE, STORIES + "/" + id, stranger, null)
                        .getStatusCode()
                        .value())
                .isEqualTo(404);
        assertThat(send(HttpMethod.PUT, STORIES + "/" + id + "/consent", stranger, consents(true, true, true))
                        .getStatusCode()
                        .value())
                .isEqualTo(404);
        assertThat(ok(send(HttpMethod.GET, STORIES, token, null)).size()).isEqualTo(1);
        assertThat(send(HttpMethod.DELETE, STORIES + "/" + id, token, null)
                        .getStatusCode()
                        .value())
                .isEqualTo(204);
        assertThat(ok(send(HttpMethod.GET, STORIES, token, null)).size()).isZero();
    }

    @Test
    void withoutConsentNoSignalReachesAnyProduct() {
        String token = register();
        String id = created(token, Map.of("text", STORY)).get("id").asString();
        assertThat(rows("amber_story_signals", id)
                        + rows("harbor_story_suggestions", id)
                        + rows("savour_story_hints", id))
                .isZero();
        assertThat(send(HttpMethod.GET, "/api/v1/harbor/story", token, null)
                        .getStatusCode()
                        .value())
                .isEqualTo(204);
        assertThat(send(HttpMethod.GET, "/api/v1/savour/story-look", token, null)
                        .getStatusCode()
                        .value())
                .isEqualTo(204);

        // Harbor only: Harbor gets it, Amber and Savour still do not.
        ok(send(HttpMethod.PUT, STORIES + "/" + id + "/consent", token, consents(false, true, false)));
        assertThat(rows("harbor_story_suggestions", id)).isEqualTo(1);
        assertThat(rows("amber_story_signals", id) + rows("savour_story_hints", id))
                .isZero();

        // Switching it off again makes Harbor forget.
        ok(send(HttpMethod.PUT, STORIES + "/" + id + "/consent", token, consents(false, false, false)));
        assertThat(rows("harbor_story_suggestions", id)).isZero();

        // All on, then deleting the story removes every product's copy.
        ok(send(HttpMethod.PUT, STORIES + "/" + id + "/consent", token, consents(true, true, true)));
        assertThat(rows("amber_story_signals", id)
                        + rows("harbor_story_suggestions", id)
                        + rows("savour_story_hints", id))
                .isEqualTo(3);
        send(HttpMethod.DELETE, STORIES + "/" + id, token, null);
        assertThat(rows("amber_story_signals", id)
                        + rows("harbor_story_suggestions", id)
                        + rows("savour_story_hints", id))
                .isZero();
    }

    @Test
    void harborSuggestsAndSavesOnlyWhatThePersonConfirms() {
        String token = register();
        String id = created(token, Map.of("text", STORY, "consents", consents(false, true, false)))
                .get("id")
                .asString();
        JsonNode suggestion = ok(send(HttpMethod.GET, "/api/v1/harbor/story", token, null));
        assertThat(suggestion.get("profession").asString()).isEqualTo("software developer");
        assertThat(suggestion.get("skills").toString()).contains("Java");
        assertThat(suggestion.get("careerStory").asString()).contains("I work as a software developer");
        // Nothing is saved before the person confirms.
        assertThat(ok(send(HttpMethod.GET, "/api/v1/harbor/profile", token, null))
                        .get("skills")
                        .size())
                .isZero();

        JsonNode profile = ok(send(
                HttpMethod.POST,
                "/api/v1/harbor/story/accept",
                token,
                Map.of("storyId", id, "headline", "software developer", "skills", List.of("Java", "Hacking NASA"))));
        assertThat(profile.get("headline").asString()).isEqualTo("Software developer");
        assertThat(profile.get("skills").toString()).contains("Java").doesNotContain("NASA");
        assertThat(send(HttpMethod.GET, "/api/v1/harbor/story", token, null)
                        .getStatusCode()
                        .value())
                .isEqualTo(204);
    }

    @Test
    void savourTurnsTheOccasionIntoOneLook() {
        String token = register();
        created(token, Map.of("text", STORY, "consents", consents(false, false, true)));
        JsonNode look = ok(send(HttpMethod.GET, "/api/v1/savour/story-look", token, null));
        assertThat(look.get("label").asString()).isEqualTo("graduation day");
        assertThat(look.get("mood").asString()).isEqualTo("ELEGANT");
        assertThat(look.at("/look/title").asString()).isEqualTo("For your graduation day");
    }

    @Test
    void amberShowsSharedTraitsOnlyBetweenPeopleWhoBothShare() {
        String area = "Story town " + UUID.randomUUID();
        String anna = joinAmber("Anna", area);
        String mia = joinAmber("Mia", area);
        created(anna, Map.of("text", STORY, "consents", consents(true, false, false)));
        String miaStory = created(mia, Map.of("text", "My dream is a promotion at work, and I love my job a lot."))
                .get("id")
                .asString();
        assertThat(ok(send(HttpMethod.GET, "/api/v1/amber/suggestions", anna, null))
                        .toString())
                .doesNotContain("You both value");
        assertThat(ok(send(HttpMethod.GET, "/api/v1/amber/profile", anna, null))
                        .at("/story/traits")
                        .toString())
                .contains("ambition");

        ok(send(HttpMethod.PUT, STORIES + "/" + miaStory + "/consent", mia, consents(true, false, false)));
        JsonNode suggestions = ok(send(HttpMethod.GET, "/api/v1/amber/suggestions", anna, null));
        assertThat(suggestions.toString()).contains("You both value ambition");
        assertThat(suggestions.findValue("story").get("excerpt").asString()).startsWith("My dream");
    }

    @Test
    void echoStoryLessonsFollowOnePatternInEveryLanguage() {
        String token = register();
        JsonNode catalog = ok(send(HttpMethod.GET, "/api/v1/echo/story-lessons", token, null));
        assertThat(catalog.get("languages").findValuesAsString("code")).containsExactly("pl", "da", "de", "es");
        for (String language : List.of("pl", "da", "de", "es")) {
            JsonNode lesson = ok(send(
                    HttpMethod.POST,
                    "/api/v1/echo/story-lessons",
                    token,
                    Map.of("language", language, "readyId", "new-city")));
            assertThat(lesson.get("target").asString()).isNotBlank();
            assertThat(lesson.get("original").asString()).startsWith("I live in a new city");
            assertThat(lesson.get("chunks").size()).isBetween(3, 5);
            assertThat(lesson.at("/retell/past").asString()).isNotBlank();
            assertThat(lesson.at("/retell/future").asString()).isNotBlank();
            assertThat(lesson.at("/retell/thirdPerson").asString()).isNotBlank();
            assertThat(lesson.get("exam").isNull()).isEqualTo(language.equals("es"));
            if (!language.equals("es"))
                assertThat(lesson.at("/exam/examId").asString()).isNotBlank();
        }
        // The person's own story needs the model; without a key the lesson says so instead of failing.
        String id = created(token, Map.of("text", STORY)).get("id").asString();
        JsonNode own = ok(send(
                HttpMethod.POST,
                "/api/v1/echo/story-lessons",
                token,
                Map.of("language", "es", "storyId", id, "useAi", true)));
        assertThat(own.get("target").isNull()).isTrue();
        assertThat(own.get("notice").asString()).contains("not switched on");

        // Chunks become phrase cards in that language's deck, once.
        Map<String, Object> save =
                Map.of("language", "es", "chunks", List.of(Map.of("phrase", "echar de menos", "meaning", "to miss")));
        assertThat(ok(send(HttpMethod.POST, "/api/v1/echo/story-lessons/cards", token, save))
                        .size())
                .isEqualTo(1);
        assertThat(ok(send(HttpMethod.POST, "/api/v1/echo/story-lessons/cards", token, save))
                        .size())
                .isZero();
        assertThat(send(
                                HttpMethod.POST,
                                "/api/v1/echo/story-lessons",
                                token,
                                Map.of("language", "sv", "readyId", "new-city"))
                        .getStatusCode()
                        .value())
                .isEqualTo(400);
    }

    @Test
    void storyPulseIsOwnerOnlyAndHidesGroupsUnderFive() {
        String profession =
                "pulse tester " + Long.toString(System.nanoTime(), 36).replaceAll("[0-9]", "x");
        String stranger = register();
        assertThat(send(HttpMethod.GET, "/api/v1/workspace/story-pulse", stranger, null)
                        .getStatusCode()
                        .value())
                .isEqualTo(403);
        String owner = register("story-owner@deepwater.test");
        for (int i = 0; i < 4; i++) {
            String account = newAccount();
            insertStory(account, profession);
            if (i == 0) insertStory(account, profession); // one person with two stories counts once
        }
        JsonNode pulse = ok(send(HttpMethod.GET, "/api/v1/workspace/story-pulse", owner, null));
        assertThat(pulse.get("minGroup").asInt()).isEqualTo(5);
        assertThat(pulse.get("professions").toString()).doesNotContain(profession);
        insertStory(newAccount(), profession);
        pulse = ok(send(HttpMethod.GET, "/api/v1/workspace/story-pulse", owner, null));
        assertThat(pulse.toString()).doesNotContain("account").doesNotContain("text");
        JsonNode group = null;
        for (JsonNode count : pulse.get("professions"))
            if (count.get("value").asString().equals(profession)) group = count;
        assertThat(group).isNotNull();
        assertThat(group.get("people").asInt()).isEqualTo(5);

        JsonNode proposed = ok(send(HttpMethod.POST, "/api/v1/workspace/story-pulse/proposals", owner, null));
        assertThat(proposed.get("roleId").asString()).isEqualTo("product-manager");
        assertThat(proposed.get("tasks").toString()).contains("PROPOSED");
        // Asking again proposes nothing twice.
        JsonNode again = ok(send(HttpMethod.POST, "/api/v1/workspace/story-pulse/proposals", owner, null));
        assertThat(again.get("tasks").size()).isZero();
    }

    private void insertStory(String accountId, String profession) {
        db.update(
                "insert into story(id,account_id,text,source_language,profession,life_event) values(?,?,?,?,?,?)",
                UUID.randomUUID().toString(),
                accountId,
                "A story for the pulse test.",
                "en",
                profession,
                "TRAVEL");
    }

    /** Registers a new person and returns their account id. */
    private String newAccount() {
        String email = "story-" + UUID.randomUUID() + "@example.test";
        register(email);
        return db.queryForObject("select id from accounts where email=?", String.class, email);
    }

    private String joinAmber(String name, String area) {
        String token = register();
        var body = new HashMap<String, Object>();
        body.put("displayName", name);
        body.put("age", 29);
        body.put("confirmAdult", true);
        body.put("area", area);
        body.put("intents", List.of("FRIENDS"));
        body.put("interests", List.of());
        body.put("visible", true);
        assertThat(send(HttpMethod.PUT, "/api/v1/amber/profile", token, body)
                        .getStatusCode()
                        .value())
                .isEqualTo(200);
        return token;
    }

    private int rows(String table, String storyId) {
        return db.queryForObject("select count(*) from " + table + " where story_id=?", Integer.class, storyId);
    }

    private static Map<String, Object> consents(boolean amber, boolean harbor, boolean savour) {
        return Map.of("amber", amber, "harbor", harbor, "savour", savour);
    }

    private JsonNode created(String token, Map<String, Object> body) {
        ResponseEntity<String> response = send(HttpMethod.POST, STORIES, token, body);
        assertThat(response.getStatusCode().value()).as(response.getBody()).isEqualTo(201);
        return json.readTree(response.getBody());
    }

    private JsonNode ok(ResponseEntity<String> response) {
        assertThat(response.getStatusCode().value()).as(response.getBody()).isEqualTo(200);
        return json.readTree(response.getBody());
    }

    private String register() {
        return register("story-" + UUID.randomUUID() + "@example.test");
    }

    private String register(String email) {
        var body = http.postForObject(
                "/api/v1/auth/register",
                Map.of("name", "Story Tester", "email", email, "password", "A-good-demo-password-2026"),
                Map.class);
        return (String) body.get("token");
    }

    private ResponseEntity<String> send(HttpMethod method, String path, String token, Object body) {
        var headers = new HttpHeaders();
        headers.setBearerAuth(token);
        headers.setContentType(MediaType.APPLICATION_JSON);
        return http.exchange(path, method, new HttpEntity<>(body, headers), String.class);
    }
}
