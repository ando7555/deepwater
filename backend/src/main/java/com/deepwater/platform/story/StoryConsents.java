package com.deepwater.platform.story;

/** Which products may use what a story says. All false unless the person switched one on. */
public record StoryConsents(boolean amber, boolean harbor, boolean savour) {
    public static final StoryConsents NONE = new StoryConsents(false, false, false);

    public boolean allows(StoryProduct product) {
        return switch (product) {
            case AMBER -> amber;
            case HARBOR -> harbor;
            case SAVOUR -> savour;
        };
    }
}
