package com.deepwater.savour;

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
 * The AI stylist uses the same hosted model settings as Ask Deepwater (ASSISTANT_PROVIDER=gemini and
 * OPENAI_COMPAT_API_KEY). SAVOUR_AI_MODEL picks another model of that provider. Without a key the stylist works
 * on rules only, and says so.
 */
@Configuration
public class SavourConfiguration {
    private static final Logger log = LoggerFactory.getLogger(SavourConfiguration.class);
    static final String GEMINI_URL = "https://generativelanguage.googleapis.com/v1beta/openai";

    @Bean
    @ConditionalOnMissingBean(AiStylist.class)
    AiStylist aiStylist(
            @Value("${deepwater.assistant.provider:auto}") String provider,
            @Value("${deepwater.assistant.openai-compatible.base-url:}") String url,
            @Value("${deepwater.assistant.openai-compatible.api-key:}") String key,
            @Value("${deepwater.assistant.openai-compatible.model:}") String model,
            @Value("${deepwater.assistant.openai-compatible.company:}") String company,
            @Value("${deepwater.savour.model:}") String fashionModel,
            ObjectMapper json,
            AiCalls calls,
            GeminiModels geminiModels) {
        String choice = provider == null ? "" : provider.strip().toLowerCase();
        if (blank(key) || !(choice.equals("gemini") || choice.equals("openai-compatible"))) {
            log.info(
                    "AI stylist: off (needs ASSISTANT_PROVIDER=gemini or openai-compatible with OPENAI_COMPAT_API_KEY). Rules only.");
            return AiStylist.OFF;
        }
        boolean gemini = choice.equals("gemini");
        String base = firstSet(url, gemini ? GEMINI_URL : null);
        String configured = firstSet(fashionModel, model);
        String chosen = gemini ? geminiModels.resolve(base, key, configured) : configured;
        if (base == null || chosen == null) return AiStylist.OFF;
        log.info("AI stylist: {}", chosen);
        String sharesWith = firstSet(company, gemini ? "Google" : "the AI provider");
        return new OpenAiCompatibleStylist(base, key, chosen, sharesWith, Duration.ofSeconds(60), json, calls);
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }

    private static String firstSet(String value, String fallback) {
        return blank(value) ? fallback : value;
    }
}
