package com.deepwater.echo;

import com.deepwater.common.ai.AiCalls;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The grammar vector search is off unless ECHO_GRAMMAR_VECTORS=true and a Gemini or OpenAI-compatible key is set.
 * Off means the keyword match answers every search (ADR-0003 §6), and nothing else changes.
 */
@Configuration
public class GrammarVectorConfiguration {
    private static final Logger log = LoggerFactory.getLogger(GrammarVectorConfiguration.class);

    @Bean
    @ConditionalOnMissingBean(TextEmbedder.class)
    TextEmbedder grammarEmbedder(
            @Value("${deepwater.echo.grammar.vectors:false}") boolean enabled,
            @Value("${deepwater.echo.grammar.embedding-model:gemini-embedding-001}") String model,
            @Value("${deepwater.assistant.provider:auto}") String provider,
            @Value("${deepwater.assistant.openai-compatible.base-url:}") String url,
            @Value("${deepwater.assistant.openai-compatible.api-key:}") String key,
            @Value("${deepwater.assistant.openai-compatible.company:}") String company,
            AiCalls calls) {
        String choice = provider == null ? "" : provider.strip().toLowerCase();
        boolean gemini = choice.equals("gemini");
        if (!enabled || blank(key) || !(gemini || choice.equals("openai-compatible"))) {
            log.info("Echo grammar search: keyword match only (vectors off).");
            return TextEmbedder.OFF;
        }
        String base = url;
        if (blank(base)) base = gemini ? EchoStoryConfiguration.GEMINI_URL : null;
        if (base == null || blank(model)) return TextEmbedder.OFF;
        log.info("Echo grammar search: vectors on, model {}.", model);
        String sharesWith = company;
        if (blank(sharesWith)) sharesWith = gemini ? "Google" : "the AI provider";
        return new OpenAiCompatibleEmbedder(base, key, model, sharesWith, Duration.ofSeconds(10), calls);
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }
}
