package com.deepwater.harbor;

import java.util.List;
import java.util.Locale;

/**
 * Writes the first draft of a cover letter for one matched job. The person always reads, can edit and must approve
 * it before anything is sent. {@link #TEMPLATE} is the fallback when no AI model is set up: a plain letter built
 * from the profile and the match, with no model call.
 */
public interface CoverLetterWriter {
    /** Who wrote the draft, shown to the person ("template" or the model's name). */
    String name();

    /**
     * Only the profile's headline, summary, skills and years go out, plus the posting itself. Never the person's
     * name, email or CV file: the greeting and signature are added afterwards by {@link AutoApplyService}.
     */
    String body(Applicant applicant, JobSearchService.JobView job, JobMatcher.Match match);

    record Applicant(
            String headline, String summary, List<String> skills, Integer yearsExperience, List<String> languages) {
        static Applicant of(TalentProfile profile) {
            return new Applicant(
                    profile.headline(),
                    profile.summary(),
                    profile.skills(),
                    profile.yearsExperience(),
                    profile.languages());
        }
    }

    CoverLetterWriter TEMPLATE = new CoverLetterWriter() {
        @Override
        public String name() {
            return "template";
        }

        @Override
        public String body(Applicant applicant, JobSearchService.JobView job, JobMatcher.Match match) {
            String role = blank(applicant.headline())
                    ? "software professional"
                    : applicant.headline().strip();
            StringBuilder text = new StringBuilder();
            text.append("I am writing to apply for the ")
                    .append(job.title())
                    .append(" role at ")
                    .append(job.company())
                    .append(". ");
            text.append("I am ").append(article(role)).append(role);
            if (applicant.yearsExperience() != null && applicant.yearsExperience() > 0)
                text.append(" with ").append(applicant.yearsExperience()).append(" years of experience");
            text.append(".");
            List<String> skills = match.matchedSkills().isEmpty() ? applicant.skills() : match.matchedSkills();
            if (!skills.isEmpty())
                text.append(" My work with ")
                        .append(list(skills.subList(0, Math.min(5, skills.size()))))
                        .append(" fits what this role asks for.");
            if (!blank(applicant.summary()))
                text.append("\n\n").append(applicant.summary().strip());
            text.append("\n\nI would welcome the chance to talk about how I can help ")
                    .append(job.company())
                    .append(". Thank you for your time.");
            return text.toString();
        }

        private static String article(String role) {
            return "aeiou".indexOf(role.toLowerCase(Locale.ROOT).charAt(0)) >= 0 ? "an " : "a ";
        }
    };

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }

    private static String list(List<String> items) {
        if (items.size() == 1) return items.getFirst();
        return String.join(", ", items.subList(0, items.size() - 1)) + " and " + items.getLast();
    }
}
