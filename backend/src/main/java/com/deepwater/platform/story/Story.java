package com.deepwater.platform.story;

import java.time.Instant;

/**
 * One story a person told, with what it says ({@code signals}) and who may use that ({@code consents}).
 * {@code readBy} is "AI" or "RULES": which reader produced the signals.
 */
public record Story(
        String id,
        String text,
        String sourceLanguage,
        Instant createdAt,
        StoryConsents consents,
        StorySignals signals,
        String readBy) {}
