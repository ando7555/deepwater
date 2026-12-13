package com.deepwater.savour;

import com.deepwater.savour.Savour.Category;
import com.deepwater.savour.Savour.Item;
import com.deepwater.savour.Savour.LookRequest;
import com.deepwater.savour.Savour.Preferences;
import java.util.List;

/**
 * The port to a hosted AI model that suggests looks. It answers with raw suggestions; {@link SavourService} checks
 * every piece against the person's wardrobe before anything is shown. {@link #OFF} when no model is configured.
 */
public interface AiStylist {
    AiStylist OFF = new AiStylist() {
        @Override
        public boolean available() {
            return false;
        }

        @Override
        public String sharesWith() {
            return null;
        }

        @Override
        public List<Suggestion> suggest(
                LookRequest request, List<Item> wardrobe, Preferences preferences, List<String> loved) {
            return List.of();
        }
    };

    boolean available();

    /** The company that receives the wardrobe list and the request, for example "Google". */
    String sharesWith();

    /** Up to three looks. {@code loved} are names of pieces the person liked before. May throw when the call fails. */
    List<Suggestion> suggest(LookRequest request, List<Item> wardrobe, Preferences preferences, List<String> loved);

    /** One look as the model wrote it: owned item ids, plain extra pieces to add, reasons and a tip. */
    record Suggestion(String title, List<String> itemIds, List<Extra> extras, List<String> why, String tip) {}

    /** A piece the person does not own yet; {@code category} and {@code colour} may be null. */
    record Extra(String name, Category category, String colour) {
        static Extra of(String name) {
            return new Extra(name, null, null);
        }
    }
}
