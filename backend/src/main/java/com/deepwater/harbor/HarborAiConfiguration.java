package com.deepwater.harbor;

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
 * Harbor's cover letter drafts use the same hosted model settings as Ask Deepwater (ASSISTANT_PROVIDER=gemini and
 * OPENAI_COMPAT_API_KEY). Without them Harbor writes drafts from a template and says so.
 */
@Configuration
public class HarborAiConfiguration {
    private static final Logger log = LoggerFactory.getLogger(HarborAiConfiguration.class);
    static final String GEMINI_URL = "https://generativelanguage.googleapis.com/v1beta/openai";

    @Bean
    @ConditionalOnMissingBean(CoverLetterWriter.class)
    CoverLetterWriter coverLetterWriter(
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
            log.info("Harbor cover letters: template only (no AI model set up).");
            return CoverLetterWriter.TEMPLATE;
        }
        boolean gemini = choice.equals("gemini");
        String base = url;
        if (blank(base) && gemini) base = GEMINI_URL;
        if (blank(base)) return CoverLetterWriter.TEMPLATE;
        String chosen = gemini ? geminiModels.resolve(base, key, model) : model;
        if (blank(chosen)) return CoverLetterWriter.TEMPLATE;
        log.info("Harbor cover letters: {}", chosen);
        String sharesWith = company;
        if (blank(sharesWith)) sharesWith = gemini ? "Google" : "the AI provider";
        return new OpenAiCompatibleCoverLetterWriter(
                base, key, chosen, sharesWith, Duration.ofSeconds(45), json, calls);
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }
}
