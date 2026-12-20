package com.deepwater.platform.story;

import java.util.Objects;
import java.util.Optional;

/**
 * Published whenever what a story shares changes: after it is told, after a consent switch, and after it is deleted
 * (then with every consent off). Products listen for it; nothing in the platform calls a product.
 *
 * <p>The signals are reachable only through {@link #signalsFor}, which answers empty for a product the person did not
 * switch on. A listener that gets empty must forget what it kept from this story. That is the consent check, in one
 * place, for every product.
 */
public final class StoryShared {
    /** How many characters of the story Amber may show on the profile card. */
    public static final int EXCERPT = 180;

    private final String accountId;
    private final String storyId;
    private final StorySignals signals;
    private final StoryConsents consents;
    private final String excerpt;

    public StoryShared(String accountId, String storyId, StorySignals signals, StoryConsents consents, String text) {
        this.accountId = Objects.requireNonNull(accountId);
        this.storyId = Objects.requireNonNull(storyId);
        this.signals = signals == null ? StorySignals.NONE : signals;
        this.consents = consents == null ? StoryConsents.NONE : consents;
        this.excerpt = excerpt(text);
    }

    public String accountId() {
        return accountId;
    }

    public String storyId() {
        return storyId;
    }

    public StoryConsents consents() {
        return consents;
    }

    /** The signals, only if the person shares this story with that product. */
    public Optional<StorySignals> signalsFor(StoryProduct product) {
        return consents.allows(product) ? Optional.of(signals) : Optional.empty();
    }

    /** The start of the story for Amber's profile card, only if the person shares the story with Amber. */
    public Optional<String> excerptForAmber() {
        return consents.amber() ? Optional.ofNullable(excerpt) : Optional.empty();
    }

    static String excerpt(String text) {
        if (text == null || text.isBlank()) return null;
        String flat = text.strip().replaceAll("\\s+", " ");
        if (flat.length() <= EXCERPT) return flat;
        int cut = flat.lastIndexOf(' ', EXCERPT - 1);
        return flat.substring(0, cut > EXCERPT / 2 ? cut : EXCERPT - 1) + "…";
    }
}
