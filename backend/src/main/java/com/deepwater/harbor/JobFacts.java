package com.deepwater.harbor;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Everything Harbor reads from a posting's own text, which does not depend on who is searching: the job family,
 * the local-language need, the catalog skills in the title and tags, the catalog skills anywhere in the text, and
 * the hiring steps, and what it says about AI-assisted versus strategic work ({@link WorkStyle}). Reading these takes about 150 regular expressions per posting, so {@link JobSearchService}
 * reads them once per posting and keeps them until the posting changes, instead of on every search.
 */
record JobFacts(
        String category,
        JobCategories.LanguageNeed language,
        List<String> titleSkills,
        Set<String> textSkills,
        HiringProcess hiringProcess,
        WorkStyle workStyle) {

    static JobFacts of(Job job) {
        String tags = String.join(" ", job.tags());
        return new JobFacts(
                JobCategories.category(job),
                JobCategories.languageNeed(job.description()),
                SkillCatalog.find(job.title() + "\n" + tags),
                new HashSet<>(SkillCatalog.find(job.title() + "\n" + tags + "\n" + job.description())),
                HiringProcess.read(job.description()),
                WorkStyle.read(job));
    }
}
