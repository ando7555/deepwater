package com.deepwater.savour;

import com.deepwater.savour.Savour.Category;
import com.deepwater.savour.Savour.Item;
import com.deepwater.savour.Savour.Look;
import com.deepwater.savour.Savour.LookRequest;
import com.deepwater.savour.Savour.Mood;
import com.deepwater.savour.Savour.Occasion;
import com.deepwater.savour.Savour.Piece;
import com.deepwater.savour.Savour.Preferences;
import com.deepwater.savour.Savour.Style;
import com.deepwater.savour.Savour.Warmth;
import com.deepwater.savour.Savour.Weather;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * The stylist that always works, with no AI: scores each piece the person owns for the occasion, weather, mood, their
 * own taste and what they said about earlier looks, then builds up to three different outfits. Every reason shown is
 * one of the rules that picked the piece, so nothing is made up. Where the wardrobe has a gap, the look names a plain
 * piece to add instead of inventing one the person owns.
 */
final class RuleStylist {
    static final int LOOKS = 3;
    private static final int REUSE_PENALTY = 4;
    private static final Set<String> NEUTRALS =
            Set.of("black", "white", "grey", "gray", "navy", "beige", "cream", "denim", "brown", "camel", "khaki");

    /** What the person told us about earlier looks: a score per owned piece and the exact outfits they rejected. */
    record History(Map<String, Integer> itemScores, Set<String> rejectedKeys) {
        static final History NONE = new History(Map.of(), Set.of());
    }

    List<Look> looks(LookRequest request, List<Item> wardrobe, Preferences preferences, History history) {
        Set<String> avoid =
                preferences.avoidColours().stream().map(RuleStylist::norm).collect(Collectors.toSet());
        List<Item> usable = wardrobe.stream()
                .filter(item -> !avoid.contains(norm(item.colour())))
                .toList();
        Map<String, Integer> used = new HashMap<>();
        List<Look> looks = new ArrayList<>();
        Set<String> keys = new LinkedHashSet<>();
        for (int attempt = 0; attempt < LOOKS * 3 && looks.size() < LOOKS; attempt++) {
            Look look = build(request, usable, preferences, history, used, looks.size());
            if (look == null) break;
            boolean ownsSomething = look.pieces().stream().anyMatch(Piece::owned);
            for (Piece piece : look.pieces()) if (piece.owned()) used.merge(piece.itemId(), 1, Integer::sum);
            if (history.rejectedKeys().contains(look.key()) || !keys.add(look.key())) {
                if (!ownsSomething) break;
                continue;
            }
            looks.add(look);
            if (!ownsSomething) break; // An empty wardrobe gives one shopping-list look, not three copies.
        }
        return looks;
    }

    private Look build(
            LookRequest request,
            List<Item> wardrobe,
            Preferences preferences,
            History history,
            Map<String, Integer> used,
            int number) {
        Map<Category, List<Scored>> best = new HashMap<>();
        for (Item item : wardrobe) {
            Scored scored = score(item, request, preferences, history, used.getOrDefault(item.id(), 0));
            best.computeIfAbsent(item.category(), c -> new ArrayList<>()).add(scored);
        }
        best.values()
                .forEach(list -> list.sort(Comparator.comparingInt(Scored::score)
                        .reversed()
                        .thenComparing(s -> s.item().id())));

        List<Piece> pieces = new ArrayList<>();
        List<String> why = new ArrayList<>();
        Scored dress = top(best, Category.DRESS);
        Scored top = top(best, Category.TOP);
        Scored bottom = top(best, Category.BOTTOM);
        int separates = (top == null ? -99 : top.score()) + (bottom == null ? -99 : bottom.score());
        // A dress wins when it scores better than a top and bottom together would on average.
        if (dress != null && (top == null || bottom == null || dress.score() * 2 >= separates)) {
            add(pieces, why, dress);
        } else {
            addOrSuggest(pieces, why, top, Category.TOP, request);
            addOrSuggest(pieces, why, bottom, Category.BOTTOM, request);
        }
        if (request.weather().needsLayer())
            addOrSuggest(pieces, why, top(best, Category.OUTERWEAR), Category.OUTERWEAR, request);
        addOrSuggest(pieces, why, top(best, Category.SHOES), Category.SHOES, request);
        boolean dressy = request.occasion() == Occasion.DATE
                || request.occasion() == Occasion.PARTY
                || request.mood() == Mood.ELEGANT
                || request.mood() == Mood.PLAYFUL;
        Scored accessory = top(best, Category.ACCESSORY);
        if (dressy && accessory != null) add(pieces, why, accessory);

        // At most three piece reasons, so the colour note still shows.
        List<String> reasons = new ArrayList<>(why.stream().distinct().limit(3).toList());
        String harmony = harmony(pieces);
        if (harmony != null) reasons.add(harmony);
        String title = request.mood().label + " " + request.occasion().label.toLowerCase(Locale.ROOT)
                + (number == 0 ? "" : " · option " + (number + 1));
        String tip = request.occasion().tip;
        if (pieces.stream().noneMatch(Piece::owned))
            tip = "Add the clothes you own under Wardrobe and the looks will be built from them.";
        return new Look(keyOf(pieces), title, pieces, reasons, tip, "RULES");
    }

    private static Scored top(Map<Category, List<Scored>> best, Category category) {
        List<Scored> list = best.get(category);
        return list == null || list.isEmpty() ? null : list.getFirst();
    }

    private static void add(List<Piece> pieces, List<String> why, Scored scored) {
        Item item = scored.item();
        pieces.add(new Piece(item.id(), item.name(), item.category(), item.colour()));
        if (!scored.reasons().isEmpty())
            why.add(item.name() + ": " + scored.reasons().getFirst());
    }

    private static void addOrSuggest(
            List<Piece> pieces, List<String> why, Scored scored, Category category, LookRequest request) {
        if (scored != null) add(pieces, why, scored);
        else pieces.add(new Piece(null, suggestion(category, request), category, null));
    }

    static Scored score(Item item, LookRequest request, Preferences preferences, History history, int timesUsed) {
        int score = 0;
        List<String> reasons = new ArrayList<>();
        Style style = item.style();
        if (style != null && request.occasion().suits.contains(style)) {
            score += 3;
            reasons.add(style.label.toLowerCase(Locale.ROOT) + " suits " + label(request.occasion()));
        }
        if (style != null && request.mood().suits.contains(style)) {
            score += 2;
            reasons.add("feels " + request.mood().label.toLowerCase(Locale.ROOT));
        }
        if (style != null && preferences.styles().contains(style)) {
            score += 2;
            reasons.add("your " + style.label.toLowerCase(Locale.ROOT) + " style");
        }
        if (style == Style.SPORTY && (request.occasion() == Occasion.INTERVIEW || request.occasion() == Occasion.WORK))
            score -= 3;
        int warmth = warmthFit(item, request.weather());
        score += warmth;
        if (warmth > 0) reasons.add("right for " + request.weather().label.toLowerCase(Locale.ROOT) + " weather");
        int feedback = Math.max(-4, Math.min(4, history.itemScores().getOrDefault(item.id(), 0) * 2));
        score += feedback;
        if (feedback > 0) reasons.addFirst("you loved it in an earlier look");
        score -= timesUsed * REUSE_PENALTY;
        return new Scored(item, score, reasons);
    }

    private static int warmthFit(Item item, Weather weather) {
        if (item.warmth() == null || item.category() == Category.ACCESSORY) return 0;
        Warmth warmth = item.warmth();
        return switch (weather) {
            case COLD -> warmth == Warmth.WARM ? 2 : warmth == Warmth.LIGHT ? -3 : 0;
            case WARM -> warmth == Warmth.LIGHT ? 2 : warmth == Warmth.WARM ? -3 : 0;
            case MILD, RAIN -> warmth == Warmth.MEDIUM ? 1 : 0;
        };
    }

    /** One plain sentence about colour, from the colours the person typed. */
    static String harmony(List<Piece> pieces) {
        List<String> colours = pieces.stream()
                .filter(Piece::owned)
                .map(Piece::colour)
                .filter(c -> c != null && !c.isBlank())
                .map(RuleStylist::norm)
                .distinct()
                .toList();
        List<String> accents =
                colours.stream().filter(c -> !NEUTRALS.contains(c)).toList();
        if (colours.size() < 2) return null;
        if (accents.isEmpty()) return "All neutral colours: calm and easy to combine.";
        if (accents.size() == 1) return "Neutrals let the " + accents.getFirst() + " stand out.";
        if (accents.size() >= 3) return "Three or more strong colours: swap one for a neutral if it feels loud.";
        return null;
    }

    static String suggestion(Category category, LookRequest request) {
        boolean smart = request.occasion() == Occasion.INTERVIEW || request.occasion() == Occasion.WORK;
        boolean cold = request.weather() == Weather.COLD;
        return switch (category) {
            case TOP -> smart ? "A plain shirt or blouse" : cold ? "A knitted jumper" : "A soft T-shirt";
            case BOTTOM -> smart ? "Tailored trousers" : "Dark jeans";
            case DRESS -> "A simple dress";
            case OUTERWEAR -> request.weather() == Weather.RAIN ? "A light raincoat" : "A warm coat";
            case SHOES -> smart ? "Clean leather shoes" : "Comfortable trainers";
            case ACCESSORY -> "One small accessory";
        };
    }

    /** The same owned pieces give the same key, whatever their order. */
    static String keyOf(List<Piece> pieces) {
        String key = pieces.stream()
                .map(p -> p.owned() ? p.itemId() : "+" + p.category())
                .sorted()
                .collect(Collectors.joining(","));
        return key.length() > 400 ? key.substring(0, 400) : key;
    }

    private static String label(Occasion occasion) {
        return switch (occasion) {
            case CASUAL -> "every day";
            case WORK, TRAVEL -> occasion.label.toLowerCase(Locale.ROOT);
            default -> "a " + occasion.label.toLowerCase(Locale.ROOT);
        };
    }

    static String norm(String colour) {
        return colour == null ? "" : colour.strip().toLowerCase(Locale.ROOT);
    }

    record Scored(Item item, int score, List<String> reasons) {}
}
