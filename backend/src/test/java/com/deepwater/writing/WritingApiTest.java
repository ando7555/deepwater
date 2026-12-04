package com.deepwater.writing;

import static org.assertj.core.api.Assertions.assertThat;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.util.LinkedMultiValueMap;

/** Hand in a photo, the (stub) AI checks it, the learner waits, the teacher verifies, the learner sees the marks. */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "spring.datasource.url=jdbc:h2:mem:writing-api;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE",
            "deepwater.teacher.email=writing-teacher@deepwater.test"
        })
@AutoConfigureTestRestTemplate
class WritingApiTest {
    @TestConfiguration
    static class StubChecker {
        @Bean
        @org.springframework.context.annotation.Primary
        WritingChecker stubWritingChecker() {
            return new WritingChecker() {
                @Override
                public boolean available() {
                    return true;
                }

                @Override
                public String sharesWith() {
                    return "Test AI";
                }

                @Override
                public WritingCheck check(WritingTasks.Task task, List<byte[]> pages) {
                    String transcript =
                            "Szanowni Czytelnicy! Biblioteka Miejska w krakowie serdecznie zaprasza na spotkanie.";
                    int words = WritingRules.countWords(transcript);
                    int penalty = WritingRules.penalty(words, task.minWords(), task.maxWords());
                    var criteria = new WritingCheck.Criteria(15, 16, 15, 14);
                    return new WritingCheck(
                            transcript,
                            words,
                            task.minWords(),
                            task.maxWords(),
                            penalty,
                            List.of(new WritingCheck.Mark(
                                    "krakowie", "Krakowie", "CAPITALS", "City names start with a capital.")),
                            List.of("kto zaprasza"),
                            criteria,
                            WritingRules.score(criteria, penalty),
                            "B1",
                            "Proszę pilnować dużych i małych liter.",
                            "Watch capital and small letters.",
                            null,
                            "AI");
                }
            };
        }
    }

    @Autowired
    TestRestTemplate http;

    @Autowired
    JdbcTemplate db;

    @Test
    void handInIsCheckedByAiThenVerifiedByTheTeacherBeforeTheLearnerSeesIt() throws Exception {
        String learner = register("learner-" + UUID.randomUUID() + "@example.test");
        String teacher = register("writing-teacher@deepwater.test");

        var tasks = get("/api/v1/writing/tasks?language=pl", learner);
        assertThat(tasks).contains("pl-b1-zaproszenie", "kto zaprasza", "\"aiCheck\":true");

        String submitted = upload("pl-b1-zaproszenie", learner, 1);
        assertThat(submitted)
                .contains("WAITING_FOR_TEACHER", "Your teacher is checking it")
                .doesNotContain("krakowie");
        String id =
                db.queryForObject("select id from writing_submissions order by created_at desc limit 1", String.class);
        assertThat(db.queryForObject("select count(*) from writing_pages where submission_id=?", Integer.class, id))
                .isEqualTo(1);

        assertThat(http.exchange("/api/v1/writing/review", HttpMethod.GET, auth(learner), String.class)
                        .getStatusCode()
                        .value())
                .isEqualTo(403);
        String queue = get("/api/v1/writing/review", teacher);
        assertThat(queue).contains(id, "krakowie", "Krakowie", "kto zaprasza", "\"words\":10", "\"penaltyPercent\":25");

        // The learner's own page is visible to them and to the teacher, not to another learner.
        assertThat(http.exchange(
                                "/api/v1/writing/submissions/" + id + "/pages/0",
                                HttpMethod.GET,
                                auth(learner),
                                byte[].class)
                        .getStatusCode()
                        .value())
                .isEqualTo(200);
        assertThat(http.exchange(
                                "/api/v1/writing/submissions/" + id + "/pages/0",
                                HttpMethod.GET,
                                auth(teacher),
                                byte[].class)
                        .getStatusCode()
                        .value())
                .isEqualTo(200);
        String other = register("other-" + UUID.randomUUID() + "@example.test");
        assertThat(http.exchange(
                                "/api/v1/writing/submissions/" + id + "/pages/0",
                                HttpMethod.GET,
                                auth(other),
                                byte[].class)
                        .getStatusCode()
                        .value())
                .isEqualTo(404);

        var edited = Map.of(
                "transcript",
                "Szanowni Czytelnicy! Biblioteka Miejska w krakowie zaprasza.",
                "marks",
                List.of(Map.of(
                        "original",
                        "krakowie",
                        "corrected",
                        "Krakowie",
                        "type",
                        "CAPITALS",
                        "explanation",
                        "Capital letter.")),
                "missingPoints",
                List.of("kto zaprasza"),
                "criteria",
                Map.of("task", 14, "coherence", 15, "vocabulary", 15, "grammar", 13),
                "scorePercent",
                -1,
                "level",
                "B1",
                "comment",
                "Kto zaprasza? Proszę pilnować dużych i małych liter.",
                "commentEnglish",
                "Who is inviting?");
        String verified = http.exchange(
                        "/api/v1/writing/review/" + id, HttpMethod.PUT, json(edited, teacher), String.class)
                .getBody();
        assertThat(verified)
                .contains(
                        "VERIFIED",
                        "\"markedBy\":\"TEACHER\"",
                        "\"words\":7",
                        "\"penaltyPercent\":28",
                        "\"scorePercent\":29");

        String mine = get("/api/v1/writing/submissions", learner);
        assertThat(mine).contains("VERIFIED", "Krakowie", "Kto zaprasza?", "\"scorePercent\":29");
        assertThat(mine).doesNotContain("aiCheck\":{");
    }

    @Test
    void withoutPermissionThePhotosNeverGoToTheAi() throws Exception {
        String email = "no-ai-" + UUID.randomUUID() + "@example.test";
        String learner = register(email);
        String body = http.exchange(
                        "/api/v1/writing/tasks/pl-b1-zaproszenie/submissions",
                        HttpMethod.POST,
                        pages(learner, 1, false),
                        String.class)
                .getBody();
        assertThat(body).contains("WAITING_FOR_TEACHER");
        String id = db.queryForObject(
                "select id from writing_submissions where account_id=(select id from accounts where email=?)",
                String.class,
                email);
        assertThat(db.queryForObject("select ai_check from writing_submissions where id=?", String.class, id))
                .isNull();
        assertThat(db.queryForObject("select ai_note from writing_submissions where id=?", String.class, id))
                .contains("chose not to use the AI check");
    }

    @Test
    void wrongInputIsRefused() throws Exception {
        String learner = register("bad-" + UUID.randomUUID() + "@example.test");
        assertThat(http.exchange(
                                "/api/v1/writing/tasks/no-such-task/submissions",
                                HttpMethod.POST,
                                pages(learner, 1),
                                String.class)
                        .getStatusCode()
                        .value())
                .isEqualTo(404);
        assertThat(http.exchange(
                                "/api/v1/writing/tasks/pl-b1-zaproszenie/submissions",
                                HttpMethod.POST,
                                pages(learner, 4),
                                String.class)
                        .getBody())
                .contains("at most 3 photos");
        assertThat(http.exchange("/api/v1/writing/tasks?language=pl", HttpMethod.GET, auth(null), String.class)
                        .getStatusCode()
                        .value())
                .isEqualTo(401);
    }

    @Test
    void rulesCountWordsAndDeductLikeTheTeacher() {
        assertThat(WritingRules.countWords("Droga Pani Aniu! Pozdrowienia z Zakopanego - jesteśmy tu."))
                .isEqualTo(8);
        assertThat(WritingRules.penalty(28, 30, 45)).isEqualTo(2);
        assertThat(WritingRules.penalty(41, 35, 50)).isZero();
        assertThat(WritingRules.penalty(55, 35, 50)).isZero();
        assertThat(WritingRules.penalty(70, 35, 50)).isEqualTo(3);
        assertThat(WritingRules.penalty(0, 150, 200)).isEqualTo(30);
    }

    private String upload(String task, String token, int count) throws Exception {
        return http.exchange(
                        "/api/v1/writing/tasks/" + task + "/submissions",
                        HttpMethod.POST,
                        pages(token, count),
                        String.class)
                .getBody();
    }

    private HttpEntity<LinkedMultiValueMap<String, Object>> pages(String token, int count) throws Exception {
        return pages(token, count, true);
    }

    private HttpEntity<LinkedMultiValueMap<String, Object>> pages(String token, int count, boolean aiConsent)
            throws Exception {
        BufferedImage image = new BufferedImage(600, 800, BufferedImage.TYPE_INT_RGB);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(image, "png", out);
        var body = new LinkedMultiValueMap<String, Object>();
        if (aiConsent) body.add("aiConsent", "true");
        for (int i = 0; i < count; i++)
            body.add("pages", new ByteArrayResource(out.toByteArray()) {
                @Override
                public String getFilename() {
                    return "page.png";
                }
            });
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.MULTIPART_FORM_DATA);
        headers.setBearerAuth(token);
        return new HttpEntity<>(body, headers);
    }

    private String get(String path, String token) {
        return http.exchange(path, HttpMethod.GET, auth(token), String.class).getBody();
    }

    private HttpEntity<Void> auth(String token) {
        HttpHeaders headers = new HttpHeaders();
        if (token != null) headers.setBearerAuth(token);
        return new HttpEntity<>(headers);
    }

    private HttpEntity<Object> json(Object body, String token) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.setBearerAuth(token);
        return new HttpEntity<>(body, headers);
    }

    private String register(String email) {
        var body = http.postForObject(
                "/api/v1/auth/register",
                Map.of("name", "Writer", "email", email, "password", "A-good-demo-password-2026"),
                Map.class);
        return (String) body.get("token");
    }
}
