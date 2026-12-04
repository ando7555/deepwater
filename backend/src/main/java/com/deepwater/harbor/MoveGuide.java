package com.deepwater.harbor;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/**
 * The step-by-step move checklist for Denmark, from harbor/move-denmark.json. Every step that states a rule links
 * the official page it came from. Steps belong to one or both tracks: EU (EU/EEA and Swiss citizens) and NON_EU
 * (everyone else, who needs a work permit). "after" lists the steps that must be done first.
 */
@Component
public class MoveGuide {
    public static final String EU = "EU";
    public static final String NON_EU = "NON_EU";

    private final Guide guide;

    public MoveGuide(ObjectMapper json) {
        try {
            guide = json.readValue(
                    new ClassPathResource("harbor/move-denmark.json")
                            .getInputStream()
                            .readAllBytes(),
                    Guide.class);
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
        validate(guide);
    }

    public Guide guide() {
        return guide;
    }

    /** The steps for one track, in order. */
    public List<Step> steps(String track) {
        return guide.steps().stream().filter(s -> s.tracks().contains(track)).toList();
    }

    public Step step(String id) {
        return guide.steps().stream().filter(s -> s.id().equals(id)).findFirst().orElse(null);
    }

    /** A broken guide file fails at start-up rather than showing a step that can never be reached. */
    static void validate(Guide guide) {
        Set<String> seen = new HashSet<>();
        Set<String> phases = new HashSet<>();
        guide.phases().forEach(p -> phases.add(p.id()));
        for (Step step : guide.steps()) {
            if (!seen.add(step.id())) throw new IllegalStateException("Duplicate move step " + step.id());
            if (!phases.contains(step.phase())) throw new IllegalStateException("Unknown phase for " + step.id());
            if (step.tracks().isEmpty() || !Set.of(EU, NON_EU).containsAll(step.tracks()))
                throw new IllegalStateException("Bad tracks for " + step.id());
            for (String before : step.after())
                if (!seen.contains(before))
                    throw new IllegalStateException(step.id() + " depends on a later or unknown step " + before);
        }
    }

    public record Guide(
            String country,
            String countryName,
            String checkedOn,
            String disclaimer,
            List<Phase> phases,
            List<Step> steps) {}

    public record Phase(String id, String title) {}

    /** app: "jobs" or "echo" when a part of Deepwater helps with this step. */
    public record Step(
            String id,
            String phase,
            List<String> tracks,
            List<String> after,
            String title,
            String why,
            List<String> how,
            Source source,
            String app) {
        public Step {
            tracks = tracks == null ? List.of() : List.copyOf(tracks);
            after = after == null ? List.of() : List.copyOf(after);
            how = how == null ? List.of() : List.copyOf(how);
        }
    }

    public record Source(String name, String url) {}
}
