package com.deepwater.platform.story;

import com.deepwater.common.ai.AiCalls;
import com.deepwater.common.ai.GeminiModels;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.ObjectMapper;

/**
 * The story reader uses the same hosted model settings as Ask AI and Savour (ASSISTANT_PROVIDER=gemini or
 * openai-compatible with OPENAI_COMPAT_API_KEY). Without them stories are read by {@link RuleStoryReader} only.
 */
@Configuration
public class StoryConfiguration {
    private static final Logger log = LoggerFactory.getLogger(StoryConfiguration.class);
    static final String GEMINI_URL = "https://generativelanguage.googleapis.com/v1beta/openai";

    @Bean
    @ConditionalOnMissingBean(StoryReader.class)
    StoryReader storyReader(
            @Value("${deepwater.assistant.provider:auto}") String provider,
            @Value("${deepwater.assistant.openai-compatible.base-url:}") String url,
            @Value("${deepwater.assistant.openai-compatible.api-key:}") String key,
            @Value("${deepwater.assistant.openai-compatible.model:}") String model,
            @Value("${deepwater.assistant.openai-compatible.company:}") String company,
            ObjectMapper json,
            AiCalls calls,
            GeminiModels geminiModels) {
        String choice = provider == null ? "" : provider.strip().toLowerCase();
        if (blank(key) || !(choice.equals("gemini") || choice.equals("openai-compatible"))) {
            log.info("Story reader: rules only (no hosted model configured).");
            return StoryReader.OFF;
        }
        boolean gemini = choice.equals("gemini");
        String base = blank(url) ? (gemini ? GEMINI_URL : null) : url;
        String chosen = gemini ? geminiModels.resolve(base, key, blank(model) ? null : model) : model;
        if (base == null || blank(chosen)) return StoryReader.OFF;
        log.info("Story reader: {}", chosen);
        String sharesWith = blank(company) ? (gemini ? "Google" : "the AI provider") : company;
        return new OpenAiCompatibleStoryReader(base, key, chosen, sharesWith, Duration.ofSeconds(45), json, calls);
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }
}
