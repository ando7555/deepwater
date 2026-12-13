package com.deepwater.common.ai;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

class GeminiModelsTest {
    private static final List<String> PREFERRED =
            List.of("gemini-4-hydrogen", "gemini-3.8-flash", "gemini-3.5-flash-lite");

    @Test
    void latestPicksTheNewestPreferredModelOnOffer() {
        assertThat(GeminiModels.choose("latest", Set.of("gemini-3.8-flash", "gemini-3.5-flash-lite"), PREFERRED))
                .isEqualTo("gemini-3.8-flash");
        assertThat(GeminiModels.choose("", Set.of("gemini-4-hydrogen", "gemini-3.8-flash"), PREFERRED))
                .isEqualTo("gemini-4-hydrogen");
    }

    @Test
    void unknownListFallsBackToTheSafeModel() {
        assertThat(GeminiModels.choose(null, Set.of(), PREFERRED)).isEqualTo("gemini-3.5-flash-lite");
        assertThat(GeminiModels.offline().resolve("http://x", "k", "auto")).isEqualTo("gemini-3.5-flash-lite");
    }

    @Test
    void aNamedModelIsUsedAsItIs() {
        assertThat(GeminiModels.choose(" gemini-3.6-flash ", Set.of(), PREFERRED))
                .isEqualTo("gemini-3.6-flash");
        assertThat(GeminiModels.offline().resolve("http://x", "k", "my-model")).isEqualTo("my-model");
    }

    @Test
    void readsIdsFromTheOpenAiStyleModelList() {
        var root = new ObjectMapper()
                .readTree("{\"data\":[{\"id\":\"models/gemini-3.8-flash\"},{\"id\":\"gemini-4-hydrogen\"},{}]}");
        assertThat(GeminiModels.ids(root)).containsExactlyInAnyOrder("gemini-3.8-flash", "gemini-4-hydrogen");
    }
}
