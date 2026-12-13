package com.deepwater.savour;

import com.deepwater.savour.AiStylist.Suggestion;
import com.deepwater.savour.Savour.AiStatus;
import com.deepwater.savour.Savour.Category;
import com.deepwater.savour.Savour.Closet;
import com.deepwater.savour.Savour.Feedback;
import com.deepwater.savour.Savour.Item;
import com.deepwater.savour.Savour.ItemInput;
import com.deepwater.savour.Savour.Look;
import com.deepwater.savour.Savour.LookRequest;
import com.deepwater.savour.Savour.LookResult;
import com.deepwater.savour.Savour.Mood;
import com.deepwater.savour.Savour.Occasion;
import com.deepwater.savour.Savour.Piece;
import com.deepwater.savour.Savour.Preferences;
import com.deepwater.savour.Savour.SavedLook;
import com.deepwater.savour.Savour.Style;
import com.deepwater.savour.Savour.Verdict;
import com.deepwater.savour.Savour.Warmth;
import com.deepwater.savour.Savour.Weather;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

/**
 * The person's wardrobe, taste and saved looks, and the stylist that turns them into outfits. The reusable Deepwater
 * cycle: the person says what they need, the stylist uses only what they listed, shows why, they choose (love it /
 * not me), and the next looks learn from that choice.
 */
@Service
public class SavourService {
    private static final Logger log = LoggerFactory.getLogger(SavourService.class);
    static final int MAX_ITEMS = 200;
    static final int MAX_SAVED = 50;
    private static final int NAME_LIMIT = 60;
    private static final int COLOUR_LIMIT = 30;
    private static final int NOTE_LIMIT = 300;

    private final JdbcTemplate db;
    private final ObjectMapper json;
    private final AiStylist ai;
    private final RuleStylist rules = new RuleStylist();

    public SavourService(JdbcTemplate db, ObjectMapper json, AiStylist ai) {
        this.db = db;
        this.json = json;
        this.ai = ai;
    }

    public Closet closet(String accountId) {
        return new Closet(
                preferences(accountId),
                items(accountId),
                saved(accountId),
                new AiStatus(ai.available(), ai.sharesWith()),
                options());
    }

    @Transactional
    public Preferences savePreferences(String accountId, Preferences input) {
        List<Style> styles = input.styles() == null
                ? List.of()
                : input.styles().stream().filter(s -> s != null).distinct().toList();
        List<String> avoid = input.avoidColours() == null
                ? List.of()
                : input.avoidColours().stream()
                        .map(RuleStylist::norm)
                        .filter(c -> !c.isBlank())
                        .distinct()
                        .limit(12)
                        .toList();
        if (avoid.stream().anyMatch(c -> c.length() > COLOUR_LIMIT || c.contains(",")))
            throw bad("Write each colour as one short word, like red or olive.");
        String note = clean(input.note(), NOTE_LIMIT, "Keep the note under " + NOTE_LIMIT + " characters.");
        String styleText = styles.stream().map(Enum::name).collect(Collectors.joining(","));
        String avoidText = String.join(",", avoid);
        int updated = db.update(
                "update savour_preferences set styles=?, avoid_colours=?, note=?, updated_at=current_timestamp where account_id=?",
                styleText,
                avoidText,
                note,
                accountId);
        if (updated == 0)
            db.update(
                    "insert into savour_preferences(account_id,styles,avoid_colours,note) values(?,?,?,?)",
                    accountId,
                    styleText,
                    avoidText,
                    note);
        return preferences(accountId);
    }

    @Transactional
    public Item addItem(String accountId, ItemInput input) {
        String name = clean(input.name(), NAME_LIMIT, "Keep the name under " + NAME_LIMIT + " characters.");
        if (name == null) throw bad("Give the piece a name, like \"white linen shirt\".");
        if (input.category() == null) throw bad("Choose what kind of piece it is.");
        String colour = clean(input.colour(), COLOUR_LIMIT, "Write the colour as one or two words.");
        Integer count =
                db.queryForObject("select count(*) from savour_items where account_id=?", Integer.class, accountId);
        if (count != null && count >= MAX_ITEMS) throw bad("The wardrobe holds up to " + MAX_ITEMS + " pieces.");
        String id = UUID.randomUUID().toString();
        db.update(
                "insert into savour_items(id,account_id,name,category,colour,style,warmth) values(?,?,?,?,?,?,?)",
                id,
                accountId,
                name,
                input.category().name(),
                colour == null ? null : colour.toLowerCase(),
                input.style() == null ? null : input.style().name(),
                input.warmth() == null ? null : input.warmth().name());
        return new Item(
                id,
                name,
                input.category(),
                colour == null ? null : colour.toLowerCase(),
                input.style(),
                input.warmth());
    }

    @Transactional
    public void deleteItem(String accountId, String itemId) {
        if (db.update("delete from savour_items where id=? and account_id=?", itemId, accountId) == 0)
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "There is no such piece in your wardrobe.");
    }

    /** Up to three looks. AI only when the person asked for it and a model is configured; rules otherwise. */
    public LookResult looks(String accountId, LookRequest input) {
        LookRequest request = new LookRequest(
                input.occasion() == null ? Occasion.CASUAL : input.occasion(),
                input.weather() == null ? Weather.MILD : input.weather(),
                input.mood() == null ? Mood.CALM : input.mood(),
                clean(input.note(), NOTE_LIMIT, "Keep the note under " + NOTE_LIMIT + " characters."),
                Boolean.TRUE.equals(input.useAi()));
        List<Item> wardrobe = items(accountId);
        Preferences preferences = preferences(accountId);
        RuleStylist.History history = history(accountId);
        String notice = null;
        if (request.useAi() && !ai.available())
            notice = "The AI stylist is not switched on here, so these looks come from Deepwater's own rules.";
        else if (request.useAi() && wardrobe.isEmpty())
            notice = "Add a few pieces to your wardrobe first; with an empty wardrobe the rules give a starter list.";
        else if (request.useAi()) {
            try {
                List<Look> looks = checked(
                        ai.suggest(request, wardrobe, preferences, lovedNames(wardrobe, history)),
                        wardrobe,
                        preferences,
                        request);
                if (!looks.isEmpty()) return new LookResult(looks, "AI", null);
                notice = "The AI stylist gave no usable look, so these come from Deepwater's own rules.";
            } catch (RuntimeException ex) {
                log.warn("AI stylist failed, using rules: {}", ex.toString());
                notice = "The AI stylist did not answer, so these looks come from Deepwater's own rules.";
            }
        }
        return new LookResult(rules.looks(request, wardrobe, preferences, history), "RULES", notice);
    }

    /** Keeps only what the person owns and may wear: unknown ids and avoided colours are dropped, texts are cut. */
    List<Look> checked(
            List<Suggestion> suggestions, List<Item> wardrobe, Preferences preferences, LookRequest request) {
        Map<String, Item> byId = wardrobe.stream().collect(Collectors.toMap(Item::id, Function.identity()));
        Set<String> avoid = new HashSet<>(preferences.avoidColours());
        List<Look> looks = new ArrayList<>();
        Set<String> keys = new HashSet<>();
        for (Suggestion suggestion : suggestions) {
            List<Piece> pieces = new ArrayList<>();
            Set<String> seen = new HashSet<>();
            for (String id : suggestion.itemIds()) {
                Item item = byId.get(id);
                if (item == null || !seen.add(id) || avoid.contains(RuleStylist.norm(item.colour()))) continue;
                pieces.add(new Piece(item.id(), item.name(), item.category(), item.colour()));
            }
            if (pieces.isEmpty()) continue;
            suggestion.extras().stream()
                    .filter(extra -> extra != null && cut(extra.name(), NAME_LIMIT) != null)
                    .filter(extra -> extra.colour() == null || !avoid.contains(RuleStylist.norm(extra.colour())))
                    .limit(2)
                    .forEach(extra -> pieces.add(new Piece(
                            null, cut(extra.name(), NAME_LIMIT), extra.category(), cut(extra.colour(), COLOUR_LIMIT))));
            String key = RuleStylist.keyOf(pieces);
            if (!keys.add(key)) continue;
            String title = cut(suggestion.title(), 80);
            List<String> why = suggestion.why().stream()
                    .map(text -> cut(text, 160))
                    .filter(text -> text != null)
                    .limit(4)
                    .toList();
            String tip = cut(suggestion.tip(), 200);
            looks.add(new Look(
                    key,
                    title == null
                            ? request.mood().label + " "
                                    + request.occasion().label.toLowerCase()
                            : title,
                    pieces,
                    why,
                    tip == null ? request.occasion().tip : tip,
                    "AI"));
        }
        return looks;
    }

    /** Love it: the look is saved and its pieces count up. Not me: the outfit is not suggested again by the rules. */
    @Transactional
    public List<SavedLook> feedback(String accountId, Feedback feedback) {
        if (feedback.look() == null || feedback.look().pieces() == null || feedback.verdict() == null)
            throw bad("Send the look and whether you love it.");
        Set<String> owned = items(accountId).stream().map(Item::id).collect(Collectors.toSet());
        List<Piece> pieces = feedback.look().pieces().stream()
                .filter(p -> p != null && p.name() != null)
                .filter(p -> p.itemId() == null || owned.contains(p.itemId()))
                .limit(8)
                .map(p -> new Piece(p.itemId(), cut(p.name(), NAME_LIMIT), p.category(), cut(p.colour(), COLOUR_LIMIT)))
                .toList();
        if (pieces.isEmpty()) throw bad("That look has no pieces from your wardrobe.");
        Look look = new Look(
                RuleStylist.keyOf(pieces),
                cut(feedback.look().title(), 80),
                pieces,
                feedback.look().why() == null
                        ? List.of()
                        : feedback.look().why().stream()
                                .map(t -> cut(t, 160))
                                .filter(t -> t != null)
                                .limit(5)
                                .toList(),
                cut(feedback.look().tip(), 200),
                "AI".equals(feedback.look().source()) ? "AI" : "RULES");
        String itemIds = pieces.stream().filter(Piece::owned).map(Piece::itemId).collect(Collectors.joining(","));
        db.update("delete from savour_looks where account_id=? and look_key=?", accountId, look.key());
        db.update(
                "insert into savour_looks(id,account_id,look_key,occasion,verdict,item_ids,look) values(?,?,?,?,?,?,?)",
                UUID.randomUUID().toString(),
                accountId,
                look.key(),
                feedback.occasion() == null ? null : feedback.occasion().name(),
                feedback.verdict().name(),
                itemIds,
                json.writeValueAsString(look));
        return saved(accountId);
    }

    @Transactional
    public void deleteLook(String accountId, String lookId) {
        if (db.update("delete from savour_looks where id=? and account_id=?", lookId, accountId) == 0)
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "There is no such saved look.");
    }

    Preferences preferences(String accountId) {
        List<Preferences> rows = db.query(
                "select styles, avoid_colours, note from savour_preferences where account_id=?",
                (rs, n) -> new Preferences(
                        split(rs.getString("styles")).stream()
                                .map(SavourService::style)
                                .filter(s -> s != null)
                                .toList(),
                        split(rs.getString("avoid_colours")),
                        rs.getString("note")),
                accountId);
        return rows.isEmpty() ? Preferences.EMPTY : rows.getFirst();
    }

    List<Item> items(String accountId) {
        return db.query(
                "select id, name, category, colour, style, warmth from savour_items where account_id=? order by created_at, id",
                (rs, n) -> new Item(
                        rs.getString("id"),
                        rs.getString("name"),
                        Category.valueOf(rs.getString("category")),
                        rs.getString("colour"),
                        style(rs.getString("style")),
                        rs.getString("warmth") == null ? null : Warmth.valueOf(rs.getString("warmth"))),
                accountId);
    }

    List<SavedLook> saved(String accountId) {
        return db.query(
                "select id, occasion, look, created_at from savour_looks where account_id=? and verdict='LOVE' order by created_at desc fetch first "
                        + MAX_SAVED + " rows only",
                (rs, n) -> new SavedLook(
                        rs.getString("id"),
                        rs.getString("occasion") == null ? null : Occasion.valueOf(rs.getString("occasion")),
                        json.readValue(rs.getString("look"), Look.class),
                        rs.getTimestamp("created_at").toInstant().toString()),
                accountId);
    }

    RuleStylist.History history(String accountId) {
        Map<String, Integer> scores = new HashMap<>();
        Set<String> rejected = new HashSet<>();
        db.query(
                "select look_key, verdict, item_ids from savour_looks where account_id=?",
                rs -> {
                    boolean love = Verdict.LOVE.name().equals(rs.getString("verdict"));
                    if (!love) rejected.add(rs.getString("look_key"));
                    for (String id : split(rs.getString("item_ids"))) scores.merge(id, love ? 1 : -1, Integer::sum);
                },
                accountId);
        return new RuleStylist.History(scores, rejected);
    }

    private static List<String> lovedNames(List<Item> wardrobe, RuleStylist.History history) {
        return wardrobe.stream()
                .filter(item -> history.itemScores().getOrDefault(item.id(), 0) > 0)
                .map(Item::name)
                .limit(20)
                .toList();
    }

    /** The choices the screen offers, with their labels. */
    static Map<String, Object> options() {
        Map<String, Object> options = new LinkedHashMap<>();
        options.put("categories", labels(Category.values(), c -> c.label));
        options.put("styles", labels(Style.values(), s -> s.label));
        options.put("warmth", labels(Warmth.values(), w -> w.label));
        options.put("occasions", labels(Occasion.values(), o -> o.label));
        options.put("weather", labels(Weather.values(), w -> w.label));
        options.put("moods", labels(Mood.values(), m -> m.label));
        return options;
    }

    private static <E extends Enum<E>> List<Map<String, String>> labels(E[] values, Function<E, String> label) {
        return Arrays.stream(values)
                .map(v -> Map.of("id", v.name(), "label", label.apply(v)))
                .toList();
    }

    private static Style style(String name) {
        if (name == null || name.isBlank()) return null;
        try {
            return Style.valueOf(name);
        } catch (IllegalArgumentException _) {
            return null;
        }
    }

    private static List<String> split(String text) {
        return text == null || text.isBlank() ? List.of() : List.of(text.split(","));
    }

    private static String clean(String text, int max, String tooLong) {
        if (text == null || text.isBlank()) return null;
        String value = text.strip();
        if (value.length() > max) throw bad(tooLong);
        return value;
    }

    private static String cut(String text, int max) {
        if (text == null || text.isBlank()) return null;
        String value = text.strip();
        return value.length() > max ? value.substring(0, max) : value;
    }

    private static ResponseStatusException bad(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
}
