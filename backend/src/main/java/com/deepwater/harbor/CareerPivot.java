package com.deepwater.harbor;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.json.JsonMapper;

/**
 * Career moves for developers who want to step away from AI-heavy coding: Product, Architecture or Hands-on
 * engineering, read from harbor/career-pivot.json. A track names the job titles that count as that move, the
 * catalog skills those roles ask for, and what each developer skill shows to an employer in that role
 * ("Kafka" becomes "has designed event flows between services"). Plain rules, no AI, so a person can check them.
 */
public final class CareerPivot {
    private static final Map<String, Track> TRACKS = load();

    private CareerPivot() {}

    /** The track with this id, or null for no career move (blank, ANY or an unknown id). */
    public static Track track(String id) {
        if (id == null || id.isBlank()) return null;
        return TRACKS.get(id.strip().toUpperCase(Locale.ROOT));
    }

    public static List<Track> tracks() {
        return List.copyOf(TRACKS.values());
    }

    /** What the person's skills show for this move, in the person's order; skills the track has no words for are left out. */
    public static List<Bridge> translate(TalentProfile profile, Track track) {
        List<Bridge> out = new ArrayList<>();
        if (track == null) return out;
        for (String skill : profile.skills()) {
            String shows = track.translations().get(SkillCatalog.canonical(skill));
            if (shows != null) out.add(new Bridge(skill, shows));
        }
        return out;
    }

    public record Track(
            String id, String label, List<String> titles, List<String> skills, Map<String, String> translations) {
        /** The first title phrase of this track that the job title contains, or null. */
        public String titleMatch(String jobTitle) {
            if (jobTitle == null) return null;
            String title = jobTitle.toLowerCase(Locale.ROOT);
            for (String phrase : titles) {
                int at = title.indexOf(phrase);
                boolean startsWord = at == 0 || (at > 0 && !Character.isLetterOrDigit(title.charAt(at - 1)));
                int end = at + phrase.length();
                boolean endsWord = end >= title.length() || !Character.isLetterOrDigit(title.charAt(end));
                if (at >= 0 && startsWord && endsWord) return phrase;
            }
            return null;
        }
    }

    /** One developer skill and what it shows to an employer in the new role. */
    public record Bridge(String skill, String shows) {}

    private record File(List<Track> tracks) {}

    private static Map<String, Track> load() {
        try {
            File file = JsonMapper.builder()
                    .build()
                    .readValue(
                            new ClassPathResource("harbor/career-pivot.json")
                                    .getInputStream()
                                    .readAllBytes(),
                            File.class);
            Map<String, Track> tracks = new LinkedHashMap<>();
            for (Track t : file.tracks()) {
                if (t.titles().isEmpty()) throw new IllegalStateException("Career move " + t.id() + " has no titles");
                for (String skill : t.skills())
                    if (!SkillCatalog.known(skill))
                        throw new IllegalStateException("Career move " + t.id() + " names unknown skill " + skill);
                tracks.put(t.id(), t);
            }
            return tracks;
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }
}
