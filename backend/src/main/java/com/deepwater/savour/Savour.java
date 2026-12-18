package com.deepwater.savour;

import java.util.List;
import java.util.Map;

/**
 * The words of Savour, Deepwater's AI fashion product: what a piece of clothing is, what the person asks
 * for, and what a suggested look is. Everything the app shows comes from these lists, so a new occasion or style is
 * one line here.
 */
public final class Savour {
    private Savour() {}

    public enum Category {
        TOP("Top"),
        BOTTOM("Trousers / skirt"),
        DRESS("Dress / one-piece"),
        OUTERWEAR("Jacket / coat"),
        SHOES("Shoes"),
        ACCESSORY("Accessory");

        public final String label;

        Category(String label) {
            this.label = label;
        }
    }

    public enum Style {
        CLASSIC("Classic"),
        MINIMAL("Minimal"),
        CASUAL("Casual"),
        SPORTY("Sporty"),
        ROMANTIC("Romantic"),
        BOLD("Bold");

        public final String label;

        Style(String label) {
            this.label = label;
        }
    }

    public enum Warmth {
        LIGHT("Light"),
        MEDIUM("Medium"),
        WARM("Warm");

        public final String label;

        Warmth(String label) {
            this.label = label;
        }
    }

    /** Where the person is going. Interview links to Harbor, date to Amber. */
    public enum Occasion {
        WORK("Work", List.of(Style.CLASSIC, Style.MINIMAL), "Check it is comfortable sitting down for a whole day."),
        INTERVIEW(
                "Job interview",
                List.of(Style.CLASSIC, Style.MINIMAL),
                "Lay it out the night before and dress one step smarter than the team you want to join."),
        DATE(
                "Date",
                List.of(Style.ROMANTIC, Style.CLASSIC, Style.BOLD),
                "Wear the piece you feel best in: being at ease is what people notice."),
        CASUAL("Everyday", List.of(Style.CASUAL, Style.MINIMAL, Style.SPORTY), "Comfort first, one detail you like."),
        PARTY("Party", List.of(Style.BOLD, Style.ROMANTIC), "One bold piece is enough; keep the rest calm."),
        TRAVEL(
                "Travel",
                List.of(Style.CASUAL, Style.SPORTY, Style.MINIMAL),
                "Layers you can take off, shoes you can walk in all day.");

        public final String label;
        public final List<Style> suits;
        public final String tip;

        Occasion(String label, List<Style> suits, String tip) {
            this.label = label;
            this.suits = suits;
            this.tip = tip;
        }
    }

    public enum Weather {
        COLD("Cold"),
        MILD("Mild"),
        WARM("Warm"),
        RAIN("Rain");

        public final String label;

        Weather(String label) {
            this.label = label;
        }

        boolean needsLayer() {
            return this == COLD || this == RAIN;
        }
    }

    /** How the person wants to feel. */
    public enum Mood {
        CALM("Calm", List.of(Style.MINIMAL, Style.CASUAL)),
        CONFIDENT("Confident", List.of(Style.CLASSIC, Style.BOLD)),
        PLAYFUL("Playful", List.of(Style.BOLD, Style.CASUAL)),
        ELEGANT("Elegant", List.of(Style.CLASSIC, Style.ROMANTIC));

        public final String label;
        public final List<Style> suits;

        Mood(String label, List<Style> suits) {
            this.label = label;
            this.suits = suits;
        }
    }

    public enum Verdict {
        LOVE,
        NOT_ME
    }

    /** One piece of clothing the person owns. */
    public record Item(String id, String name, Category category, String colour, Style style, Warmth warmth) {}

    public record ItemInput(String name, Category category, String colour, Style style, Warmth warmth) {}

    /** The person's own taste. Colours to avoid are never suggested. */
    public record Preferences(List<Style> styles, List<String> avoidColours, String note) {
        public static final Preferences EMPTY = new Preferences(List.of(), List.of(), null);
    }

    /** What the person asks for. {@code useAi} is their consent to send the wardrobe list to the AI provider. */
    public record LookRequest(Occasion occasion, Weather weather, Mood mood, String note, Boolean useAi) {}

    /** One piece in a look. {@code itemId} is null for a suggestion the person does not own yet. */
    public record Piece(String itemId, String name, Category category, String colour) {
        boolean owned() {
            return itemId != null;
        }
    }

    /** A suggested outfit. {@code key} is the same for the same set of owned pieces, so feedback can find it again. */
    public record Look(String key, String title, List<Piece> pieces, List<String> why, String tip, String source) {}

    /** The answer to one request. {@code source} is AI or RULES; {@code notice} says why when AI was asked but not used. */
    public record LookResult(List<Look> looks, String source, String notice) {}

    public record Feedback(Look look, Occasion occasion, Verdict verdict) {}

    public record SavedLook(String id, Occasion occasion, Look look, String savedAt) {}

    public record AiStatus(boolean available, String sharesWith) {}

    /** Everything the screen needs in one call. */
    public record Closet(
            Preferences preferences,
            List<Item> items,
            List<SavedLook> saved,
            AiStatus ai,
            Map<String, Object> options) {}
}
