package com.deepwater.savour;

import static org.assertj.core.api.Assertions.assertThat;

import com.deepwater.savour.AiStylist.Extra;
import com.deepwater.savour.AiStylist.Suggestion;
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
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class RuleStylistTest {
    private final RuleStylist stylist = new RuleStylist();

    private static final List<Item> WARDROBE = List.of(
            new Item("shirt", "White shirt", Category.TOP, "white", Style.CLASSIC, Warmth.MEDIUM),
            new Item("hoodie", "Grey hoodie", Category.TOP, "grey", Style.SPORTY, Warmth.WARM),
            new Item("trousers", "Navy trousers", Category.BOTTOM, "navy", Style.CLASSIC, Warmth.MEDIUM),
            new Item("joggers", "Black joggers", Category.BOTTOM, "black", Style.SPORTY, Warmth.MEDIUM),
            new Item("coat", "Camel coat", Category.OUTERWEAR, "camel", Style.CLASSIC, Warmth.WARM),
            new Item("loafers", "Brown loafers", Category.SHOES, "brown", Style.CLASSIC, null),
            new Item("trainers", "Red trainers", Category.SHOES, "red", Style.SPORTY, null));

    private static LookRequest ask(Occasion occasion, Weather weather) {
        return new LookRequest(occasion, weather, Mood.CONFIDENT, null, false);
    }

    @Test
    void anInterviewInTheColdGetsSmartPiecesAndACoat() {
        List<Look> looks = stylist.looks(
                ask(Occasion.INTERVIEW, Weather.COLD), WARDROBE, Preferences.EMPTY, RuleStylist.History.NONE);
        Look first = looks.getFirst();
        assertThat(first.pieces())
                .extracting(Piece::itemId)
                .containsExactlyInAnyOrder("shirt", "trousers", "coat", "loafers");
        assertThat(first.source()).isEqualTo("RULES");
        assertThat(first.why()).anyMatch(reason -> reason.contains("classic suits a job interview"));
        assertThat(looks).hasSizeBetween(2, 3);
        assertThat(looks.stream().map(Look::key).distinct()).hasSize(looks.size());
    }

    @Test
    void avoidedColoursAreNeverSuggested() {
        Preferences noRed = new Preferences(List.of(Style.SPORTY), List.of("Red"), null);
        List<Look> looks = stylist.looks(ask(Occasion.CASUAL, Weather.MILD), WARDROBE, noRed, RuleStylist.History.NONE);
        assertThat(looks).allSatisfy(look -> assertThat(look.pieces()).noneMatch(p -> "trainers".equals(p.itemId())));
    }

    @Test
    void anEmptyWardrobeGivesOneStarterListOfPlainPieces() {
        List<Look> looks =
                stylist.looks(ask(Occasion.WORK, Weather.RAIN), List.of(), Preferences.EMPTY, RuleStylist.History.NONE);
        assertThat(looks).hasSize(1);
        assertThat(looks.getFirst().pieces()).noneMatch(Piece::owned);
        assertThat(looks.getFirst().pieces()).extracting(Piece::name).contains("A light raincoat");
        assertThat(looks.getFirst().tip()).contains("Wardrobe");
    }

    @Test
    void lovedPiecesComeFirstAndRejectedOutfitsDoNotReturn() {
        LookRequest casual = ask(Occasion.CASUAL, Weather.MILD);
        Look before = stylist.looks(casual, WARDROBE, Preferences.EMPTY, RuleStylist.History.NONE)
                .getFirst();
        var history = new RuleStylist.History(Map.of("hoodie", 2, "joggers", 2), Set.of(before.key()));
        List<Look> after = stylist.looks(casual, WARDROBE, Preferences.EMPTY, history);
        assertThat(after).noneMatch(look -> look.key().equals(before.key()));
        assertThat(after.getFirst().why()).anyMatch(reason -> reason.contains("you loved it"));
    }

    @Test
    void colourHarmonyIsOnlyAboutTheColoursTyped() {
        assertThat(RuleStylist.harmony(List.of(
                        new Piece("a", "x", Category.TOP, "white"), new Piece("b", "y", Category.BOTTOM, "olive"))))
                .isEqualTo("Neutrals let the olive stand out.");
        assertThat(RuleStylist.harmony(List.of(new Piece("a", "x", Category.TOP, "white"))))
                .isNull();
    }

    @Test
    void anAiAnswerKeepsOnlyPiecesThePersonOwnsAndMayWear() {
        var service = new SavourService(null, JsonMapper.builder().build(), AiStylist.OFF);
        Preferences noRed = new Preferences(List.of(), List.of("red"), null);
        List<Look> looks = service.checked(
                List.of(
                        new Suggestion(
                                "Sharp",
                                List.of("shirt", "trousers", "made-up-id", "trainers", "shirt"),
                                Stream.of("A thin belt", "x".repeat(200), "third", "fourth")
                                        .map(Extra::of)
                                        .toList(),
                                List.of("Classic for an interview"),
                                "Smile."),
                        new Suggestion("Nothing real", List.of("ghost"), List.of(Extra.of("A hat")), List.of(), null)),
                WARDROBE,
                noRed,
                ask(Occasion.INTERVIEW, Weather.MILD));
        assertThat(looks).hasSize(1);
        Look look = looks.getFirst();
        assertThat(look.source()).isEqualTo("AI");
        assertThat(look.pieces().stream().filter(Piece::owned).map(Piece::itemId))
                .containsExactly("shirt", "trousers");
        assertThat(look.pieces().stream().filter(p -> !p.owned())).hasSize(2);
        assertThat(look.pieces()).allMatch(p -> p.name().length() <= 60);
    }
}
