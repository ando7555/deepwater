package com.deepwater.echo;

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

/** Story lessons use the same hosted model settings as Ask AI and Savour; without them only ready stories work. */
@Configuration
public class EchoStoryConfiguration {
    private static final Logger log = LoggerFactory.getLogger(EchoStoryConfiguration.class);
    static final String GEMINI_URL = "https://generativelanguage.googleapis.com/v1beta/openai";

    @Bean
    @ConditionalOnMissingBean(StoryTranslator.class)
    StoryTranslator storyTranslator(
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
            log.info("Echo story lessons: ready stories only (no hosted model configured).");
            return StoryTranslator.OFF;
        }
        boolean gemini = choice.equals("gemini");
        String base = blank(url) ? (gemini ? GEMINI_URL : null) : url;
        String chosen = gemini ? geminiModels.resolve(base, key, blank(model) ? null : model) : model;
        if (base == null || blank(chosen)) return StoryTranslator.OFF;
        String sharesWith = blank(company) ? (gemini ? "Google" : "the AI provider") : company;
        return new OpenAiCompatibleStoryTranslator(base, key, chosen, sharesWith, Duration.ofSeconds(60), json, calls);
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }
}
