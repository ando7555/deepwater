package com.deepwater.writing;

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
 * The AI check of handwriting uses the same hosted model settings as Ask Deepwater (ASSISTANT_PROVIDER=gemini and
 * OPENAI_COMPAT_API_KEY). WRITING_CHECK_MODEL picks another model of that provider. Without a key the check is off and
 * every hand-in goes straight to the teacher.
 */
@Configuration
public class WritingConfiguration {
    private static final Logger log = LoggerFactory.getLogger(WritingConfiguration.class);
    static final String GEMINI_URL = "https://generativelanguage.googleapis.com/v1beta/openai";

    @Bean
    @ConditionalOnMissingBean(WritingChecker.class)
    WritingChecker writingChecker(
            @Value("${deepwater.assistant.provider:auto}") String provider,
            @Value("${deepwater.assistant.openai-compatible.base-url:}") String url,
            @Value("${deepwater.assistant.openai-compatible.api-key:}") String key,
            @Value("${deepwater.assistant.openai-compatible.model:}") String model,
            @Value("${deepwater.assistant.openai-compatible.company:}") String company,
            @Value("${deepwater.writing.model:}") String writingModel,
            ObjectMapper json,
            AiCalls calls,
            GeminiModels geminiModels) {
        String choice = provider == null ? "" : provider.strip().toLowerCase();
        if (blank(key) || !(choice.equals("gemini") || choice.equals("openai-compatible"))) {
            log.info(
                    "Handwriting AI check: off (needs ASSISTANT_PROVIDER=gemini or openai-compatible with OPENAI_COMPAT_API_KEY). Teachers check by hand.");
            return WritingChecker.OFF;
        }
        boolean gemini = choice.equals("gemini");
        String base = firstSet(url, gemini ? GEMINI_URL : null);
        String configured = firstSet(writingModel, model);
        String chosen = gemini ? geminiModels.resolve(base, key, configured) : configured;
        if (base == null || chosen == null) return WritingChecker.OFF;
        log.info("Handwriting AI check: {}", chosen);
        String sharesWith = firstSet(company, gemini ? "Google" : "the AI provider");
        return new VisionWritingChecker(base, key, chosen, sharesWith, Duration.ofSeconds(120), json, calls);
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }

    /** The configured value, or the fallback when it is not set. */
    private static String firstSet(String value, String fallback) {
        return blank(value) ? fallback : value;
    }
}
