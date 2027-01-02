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
 * Harbor's AI match explanations use the same hosted model settings as Ask AI, Savour and stories
 * (ASSISTANT_PROVIDER=gemini or openai-compatible with OPENAI_COMPAT_API_KEY); HARBOR_AI_MODEL picks another model of
 * that provider. Without them Harbor explains matches with its rules only, and says so. Cover letter drafts for
 * auto-apply use the same settings; without them Harbor writes drafts from a template and says so.
 */
@Configuration
public class HarborAiConfiguration {
    private static final Logger log = LoggerFactory.getLogger(HarborAiConfiguration.class);
    static final String GEMINI_URL = "https://generativelanguage.googleapis.com/v1beta/openai";

    @Bean
    @ConditionalOnMissingBean(MatchExplainer.class)
    MatchExplainer matchExplainer(
            @Value("${deepwater.assistant.provider:auto}") String provider,
            @Value("${deepwater.assistant.openai-compatible.base-url:}") String url,
            @Value("${deepwater.assistant.openai-compatible.api-key:}") String key,
            @Value("${deepwater.assistant.openai-compatible.model:}") String model,
            @Value("${deepwater.assistant.openai-compatible.company:}") String company,
            @Value("${deepwater.harbor.ai-model:}") String harborModel,
            ObjectMapper json,
            AiCalls calls,
            GeminiModels geminiModels) {
        String choice = provider == null ? "" : provider.strip().toLowerCase();
        if (blank(key) || !(choice.equals("gemini") || choice.equals("openai-compatible"))) {
            log.info("Harbor match explanations: rules only (no hosted model configured).");
            return MatchExplainer.OFF;
        }
        boolean gemini = choice.equals("gemini");
        String base = blank(url) ? (gemini ? GEMINI_URL : null) : url;
        String configured = blank(harborModel) ? (blank(model) ? null : model) : harborModel;
        String chosen = gemini ? geminiModels.resolve(base, key, configured) : configured;
        if (base == null || blank(chosen)) return MatchExplainer.OFF;
        log.info("Harbor match explanations: {}", chosen);
        String sharesWith = blank(company) ? (gemini ? "Google" : "the AI provider") : company;
        return new OpenAiCompatibleMatchExplainer(base, key, chosen, sharesWith, Duration.ofSeconds(30), json, calls);
    }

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
