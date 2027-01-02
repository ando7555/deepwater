package com.deepwater.harbor;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

/** Career moves, work style and requirement lines: the plain rules behind Harbor's career-pivot and "Why this score". */
class CareerPivotTest {
    static final TalentProfile DEVELOPER = new TalentProfile(
            "Senior Backend Engineer",
            null,
            List.of("Java", "Spring", "Kafka", "PostgreSQL", "Agile"),
            8,
            List.of(),
            "EU_EEA",
            List.of("DK"),
            "ANY",
            null,
            false,
            null);

    static Job job(String title, String description, List<String> tags) {
        return new Job(
                "j-" + title.hashCode(),
                "SAMPLE",
                title,
                "Co",
                "DK",
                "Copenhagen",
                false,
                "UNKNOWN",
                description,
                tags,
                null,
                null);
    }

    @Test
    void tracksLoadAndUnknownIdsMeanNoMove() {
        assertThat(CareerPivot.tracks())
                .extracting(CareerPivot.Track::id)
                .containsExactly("PRODUCT", "ARCHITECTURE", "ENGINEERING");
        assertThat(CareerPivot.track("architecture").label()).isEqualTo("Architecture");
        assertThat(CareerPivot.track(null)).isNull();
        assertThat(CareerPivot.track("ANY")).isNull();
        assertThat(CareerPivot.track("")).isNull();
    }

    @Test
    void developerSkillsAreTranslatedForTheMove() {
        assertThat(CareerPivot.translate(DEVELOPER, CareerPivot.track("ARCHITECTURE")))
                .extracting(CareerPivot.Bridge::skill)
                .containsExactly("Java", "Spring", "Kafka", "PostgreSQL");
        assertThat(CareerPivot.translate(DEVELOPER, CareerPivot.track("PRODUCT")))
                .contains(new CareerPivot.Bridge("Agile", "planned sprints and kept a backlog moving"));
        assertThat(CareerPivot.translate(DEVELOPER, null)).isEmpty();
    }

    @Test
    void titlesMatchWholeWordsOnly() {
        var architecture = CareerPivot.track("ARCHITECTURE");
        assertThat(architecture.titleMatch("Senior Cloud Architect")).isEqualTo("architect");
        assertThat(architecture.titleMatch("Backend Engineer")).isNull();
        var engineering = CareerPivot.track("ENGINEERING");
        assertThat(engineering.titleMatch("SRE, Payments")).isEqualTo("sre");
        assertThat(engineering.titleMatch("Presales consultant")).isNull();
    }

    @Test
    void aMoveScoresTheRoleTitleAndNamesTheGapToClose() {
        var job = job(
                "Product Owner, Payments",
                "Own the roadmap with stakeholders. Scrum, Java services, Figma prototypes.",
                List.of());
        var facts = JobFacts.of(job);
        var skills = JobMatcher.Skills.of(DEVELOPER);
        var match = JobMatcher.match(skills, job, facts, CareerPivot.track("PRODUCT"));
        // Java + Agile = 2 of 5 skills = 24, a Product title = 25, Denmark = 15.
        assertThat(match.score()).isEqualTo(64);
        assertThat(match.missingSkills()).containsExactly("Product management", "Figma");
        assertThat(match.reasons())
                .contains(
                        "Fits your move to Product: the title says \"product owner\".",
                        "Gap to close for this move: Product management, Figma.");
        assertThat(match.parts())
                .extracting(JobMatcher.Part::rule, JobMatcher.Part::points, JobMatcher.Part::max)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple("SKILLS", 24, 60),
                        org.assertj.core.groups.Tuple.tuple("TITLE", 25, 25),
                        org.assertj.core.groups.Tuple.tuple("PLACE", 15, 15));
    }

    @Test
    void withoutAMoveTheScoreIsExactlyTheStandardRule() {
        var job = job(
                "Backend Engineer (Java)",
                "Java and Spring Boot with Kafka. Kotlin is a plus.",
                List.of("Java", "Kotlin"));
        var facts = JobFacts.of(job);
        var skills = JobMatcher.Skills.of(DEVELOPER);
        var standard = JobMatcher.match(skills, job, facts);
        assertThat(JobMatcher.match(skills, job, facts, null)).isEqualTo(standard);
        assertThat(JobMatcher.match(DEVELOPER, job)).isEqualTo(standard);
        assertThat(standard.parts()).extracting(JobMatcher.Part::points).containsExactly(36, 19, 15);
        assertThat(standard.parts().get(0).evidence())
                .containsExactly("3 of your skills appear in the posting: Java, Spring, Kafka.");
        assertThat(standard.parts().stream().mapToInt(JobMatcher.Part::points).sum())
                .isEqualTo(standard.score());
    }

    @Test
    void workStyleSaysWhetherTheRoleIsAboutAiCodingOrStrategy() {
        assertThat(WorkStyle.read(
                        job("Developer", "You ship fast with GitHub Copilot and coding agents every day.", List.of())))
                .isEqualTo(new WorkStyle(WorkStyle.AI_CODING, List.of("github copilot", "coding agents"), List.of()));
        assertThat(WorkStyle.read(job(
                                "Architect",
                                "Set technical direction with stakeholders and own the roadmap.",
                                List.of()))
                        .lean())
                .isEqualTo(WorkStyle.STRATEGIC);
        assertThat(WorkStyle.read(job("Lead", "AI-first team. Work with stakeholders.", List.of()))
                        .lean())
                .isEqualTo(WorkStyle.MIXED);
        assertThat(WorkStyle.read(job("Developer", "Java and SQL. Our domain is retail.", List.of()))
                        .lean())
                .isEqualTo(WorkStyle.NOT_STATED);
        // "copilot" inside another word does not count.
        assertThat(WorkStyle.read(job("Pilot", "Become a copilots-trainer", List.of()))
                        .aiCoding())
                .isEmpty();
    }

    @Test
    void requirementLinesAreThePostingsOwnWords() {
        String text = """
                About us: we build payments.
                What you bring:
                The Impact You Will Have
                • 5+ years of experience with Java and Spring
                - You have worked with stakeholders across teams
                * Danish is nice to have
                We offer lunch and a pension.""";
        assertThat(RequirementLines.read(text))
                .containsExactly(
                        "5+ years of experience with Java and Spring",
                        "You have worked with stakeholders across teams",
                        "Danish is nice to have");
        assertThat(RequirementLines.read(null)).isEmpty();
    }

    @Test
    void aiReplyIsCleanedToTheVocabulary() {
        var view = OpenAiCompatibleMatchExplainer.parse(
                "```json\n{summary:'Backend role with event-driven work.', workStyle:'robot', workStyleWhy:'x',"
                        + " talkingPoints:['a','b','c','d']}\n```");
        assertThat(view.summary()).isEqualTo("Backend role with event-driven work.");
        assertThat(view.workStyle()).isEqualTo(WorkStyle.NOT_STATED);
        assertThat(view.talkingPoints()).containsExactly("a", "b", "c");
    }
}
