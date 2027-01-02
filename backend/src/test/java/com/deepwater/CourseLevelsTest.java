package com.deepwater;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** The Danish course as levels: publish a level with one click, add lessons from a lesson file. Own database. */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "spring.datasource.url=jdbc:h2:mem:course-levels;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE",
            "deepwater.teacher.email=course-owner@deepwater.test"
        })
@AutoConfigureTestRestTemplate
class CourseLevelsTest {
    private static final String PUBLISH_LEVEL =
            "mutation($l:String!,$b:String!){publishEchoLevel(languageCode:$l,band:$b){band published titles}}";
    private static final String IMPORT = "mutation($c:String!){importEchoLessonFile(content:$c){saved titles}}";

    @Autowired
    TestRestTemplate http;

    @Autowired
    JdbcTemplate db;

    @Autowired
    ObjectMapper json;

    @Test
    void danishCourseGoesFromA1ThroughA2AndB1ToPd3AsDrafts() {
        var bands = db
                .queryForList(
                        "select level from echo_lessons where language_code='da' order by sort_order", String.class)
                .stream()
                .map(level -> com.deepwater.echo.EchoCourseService.bandOf(level))
                .distinct()
                .toList();
        assertThat(bands).containsSubsequence("A1", "A2", "B1", "PD3");
        assertThat(count("da", "A2")).isGreaterThanOrEqualTo(8);
        assertThat(count("da", "B1")).isGreaterThanOrEqualTo(8);
        assertThat(count("da", "PD3")).isGreaterThanOrEqualTo(5);
    }

    @Test
    void everyCatalogLessonPassesTheLessonFileCheck() throws IOException {
        for (var resource : new PathMatchingResourcePatternResolver().getResources("classpath:echo/catalog/*.json")) {
            JsonNode lesson = json.readTree(resource.getInputStream().readAllBytes());
            assertThat(com.deepwater.echo.EchoCourseService.problemsOf(lesson))
                    .as(resource.getFilename())
                    .isEmpty();
        }
    }

    @Test
    void ownerPublishesAWholeLevelAndLearnersSeeIt() {
        String owner = ownerToken();
        assertThat(graph("query{echoCourseOwner}", Map.of(), owner)).contains("true");
        String learner = register("level-learner");
        assertThat(graph("query{echoCourseOwner}", Map.of(), learner)).contains("false");
        graph(
                "mutation{startEcho(goal:\"Pass PD3\",languageCode:\"da\",selfReportedLevel:\"some\"){onboarded}}",
                Map.of(),
                learner);

        int a2 = count("da", "A2");
        String result = graph(PUBLISH_LEVEL, Map.of("l", "da", "b", "a2"), owner);
        assertThat(result).contains("\"band\":\"A2\"", "\"published\":" + a2, "Say what you did: the past tense");
        assertThat(db.queryForObject(
                        "select count(*) from echo_lessons where language_code='da' and level like 'A2%' and review_status<>'PUBLISHED'",
                        Integer.class))
                .isZero();
        assertThat(db.queryForObject(
                        "select count(*) from echo_lessons where language_code='da' and level like 'B1%' and review_status='PUBLISHED'",
                        Integer.class))
                .isZero();
        assertThat(graph("query{echoHome{lessons{title level}}}", Map.of(), learner))
                .contains("Say what you did: the past tense")
                .doesNotContain("B1 ·");

        assertThat(post(PUBLISH_LEVEL, Map.of("l", "da", "b", "A2"), owner))
                .contains("Nothing in A2 is waiting to be published.");
        assertThat(post(PUBLISH_LEVEL, Map.of("l", "da", "b", "B1"), learner))
                .contains("Teacher access is not enabled");
        assertThat(post(PUBLISH_LEVEL, Map.of("l", "sv", "b", "B1"), owner))
                .contains("Choose Danish, German, Polish or Spanish.");
    }

    @Test
    void lessonFileWithAListIsSavedAsDrafts() {
        String owner = ownerToken();
        String title = "Uploaded " + UUID.randomUUID();
        String file = """
            {"lessons":[{"languageCode":"da","title":"%s","level":"B1 · uploaded","topic":"Uploads","objective":"Check uploads.",
              "explanation":"A lesson from a file.","exercises":[
                {"taskType":"SELECT","prompt":"Pick A","expectedAnswer":"A","options":[{"key":"A","text":"a"},{"key":"B","text":"b"}]},
                {"taskType":"TEXT","prompt":"Type ja","expectedAnswer":"ja","acceptedAnswers":["jo"]},
                {"taskType":"TRANSFER","prompt":"Write freely."}]}]}""".formatted(title);
        assertThat(graph(IMPORT, Map.of("c", file), owner)).contains("\"saved\":1", title);
        assertThat(db.queryForObject("select review_status from echo_lessons where title=?", String.class, title))
                .isEqualTo("DRAFT");
        assertThat(db.queryForObject("select skill_key from echo_lessons where title=?", String.class, title))
                .isEqualTo("danish.uploads");
        assertThat(db.queryForObject("select source_reference from echo_lessons where title=?", String.class, title))
                .startsWith("Lesson file uploaded by the owner");
    }

    @Test
    void badLessonFileListsEveryProblemAndSavesNothing() {
        String owner = ownerToken();
        int before = db.queryForObject("select count(*) from echo_lessons", Integer.class);
        String file = """
            [{"languageCode":"da","title":"Good one","level":"A2 · ok","topic":"t","objective":"o","explanation":"e",
              "exercises":[{"taskType":"TEXT","prompt":"p","expectedAnswer":"x"}]},
             {"languageCode":"sv","title":"Bad one","level":"Level two","exercises":[
               {"taskType":"SELECT","prompt":"p","expectedAnswer":"C","options":[{"key":"A","text":"a"},{"key":"B","text":"b"}]},
               {"taskType":"QUIZ","prompt":"p"}]}]""";
        String result = post(IMPORT, Map.of("c", file), owner);
        assertThat(result)
                .contains(
                        "Nothing was saved",
                        "Lesson 2 (“Bad one”): languageCode must be",
                        "level should start with the level",
                        "topic is missing",
                        "explanation is missing",
                        "the expectedAnswer \\\"C\\\" is not one of the option keys",
                        "exercise 2 needs a taskType");
        assertThat(result).doesNotContain("Good one\\u201d)");
        assertThat(db.queryForObject("select count(*) from echo_lessons", Integer.class))
                .isEqualTo(before);

        assertThat(post(IMPORT, Map.of("c", "not json"), owner)).contains("This is not a lesson file");
        assertThat(post(IMPORT, Map.of("c", "[]"), owner)).contains("The file has no lessons in it.");
        assertThat(post(IMPORT, Map.of("c", "{}"), register("x"))).contains("Teacher access is not enabled");
    }

    private int count(String language, String band) {
        return (int) db
                .queryForList(
                        "select level from echo_lessons where language_code=? and review_status<>'ARCHIVED'",
                        String.class,
                        language)
                .stream()
                .filter(level ->
                        com.deepwater.echo.EchoCourseService.bandOf(level).equals(band))
                .count();
    }

    private String register(String name) {
        var body = http.postForObject(
                "/api/v1/auth/register",
                Map.of(
                        "name",
                        name,
                        "email",
                        name + "-" + UUID.randomUUID() + "@example.test",
                        "password",
                        "A-good-demo-password-2026"),
                Map.class);
        return (String) body.get("token");
    }

    private String ownerToken() {
        var ids = db.query(
                "select id from accounts where email=?", (rs, row) -> rs.getString(1), "course-owner@deepwater.test");
        if (ids.isEmpty()) {
            var body = http.postForObject(
                    "/api/v1/auth/register",
                    Map.of(
                            "name",
                            "Owner",
                            "email",
                            "course-owner@deepwater.test",
                            "password",
                            "A-good-demo-password-2026"),
                    Map.class);
            return (String) body.get("token");
        }
        String token = UUID.randomUUID().toString();
        db.update(
                "insert into user_sessions(token,account_id,expires_at) values(?,?,?)",
                token,
                ids.getFirst(),
                java.sql.Timestamp.from(java.time.Instant.now().plusSeconds(3600)));
        return token;
    }

    private String graph(String query, Map<String, ?> variables, String token) {
        String result = post(query, variables, token);
        assertThat(result).doesNotContain("\"errors\"");
        return result;
    }

    private String post(String query, Map<String, ?> variables, String token) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        if (token != null) headers.setBearerAuth(token);
        return http.postForObject(
                "/graphql", new HttpEntity<>(Map.of("query", query, "variables", variables), headers), String.class);
    }
}
