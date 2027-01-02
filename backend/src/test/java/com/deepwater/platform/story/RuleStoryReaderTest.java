package com.deepwater.platform.story;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class RuleStoryReaderTest {
    private final RuleStoryReader reader = new RuleStoryReader();

    @Test
    void readsTraitsProfessionLifeEventOccasionAndStyleFromKeywords() {
        StorySignals s = reader.read(
                "I moved to Copenhagen last year. I work as a nurse and I love to help people. "
                        + "My dream is to lead a team. Next month is my graduation and I want to look elegant.",
                "en");
        assertThat(s.traits()).containsExactly("ambition", "empathy");
        assertThat(s.profession()).isEqualTo("nurse");
        assertThat(s.lifeEvent()).isEqualTo("MOVED_COUNTRY");
        assertThat(s.occasion()).isEqualTo("GRADUATION");
        assertThat(s.styleWords()).containsExactly("elegant");
        assertThat(s.skills()).contains("leadership");
    }

    @Test
    void readsOtherLanguagesWithoutAccents() {
        assertThat(reader.read("Echo de menos a mi familia. Hoy es mi boda y soy enfermera.", "es")
                        .occasion())
                .isEqualTo("WEDDING");
        assertThat(reader.read("Jestem programista i przeprowadziłem się do Danii.", "pl")
                        .profession())
                .isEqualTo("software developer");
        assertThat(reader.read("Jeg flyttede til Aarhus og jeg er sygeplejerske.", "da")
                        .lifeEvent())
                .isEqualTo("MOVED_COUNTRY");
    }

    @Test
    void readsWordFormsFoundOnTheLiveApp() {
        assertThat(reader.read("I moved to Copenhagen for a new job. Next month I graduate.", "en")
                        .occasion())
                .isEqualTo("GRADUATION");
        assertThat(reader.read("Jestem pielęgniarką. Lubię pomagać ludziom.", "pl")
                        .traits())
                .contains("empathy");
    }

    @Test
    void neverGuessesFromPartsOfWords() {
        StorySignals s = reader.read("I was inspired by a kindergarten that is already ready.", "en");
        assertThat(s.lifeEvent()).isNull(); // "fired" inside "inspired" is not a lost job
        assertThat(s.traits()).doesNotContain("empathy"); // "kind" inside "kindergarten"
        assertThat(reader.read("Nothing in particular happened on Tuesday at all.", "en")
                        .isEmpty())
                .isTrue();
    }
}
