package com.deepwater.harbor;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;

/** Scores every recent posting against the person's profile, then applies the filters they chose. */
@Service
public class JobSearchService {
    private static final String NOT_NEEDED = "NOT_NEEDED";
    private static final String OFFERED = "OFFERED";
    private static final String SAMPLE = "SAMPLE";
    private final JobCatalogService catalog;
    private final TalentProfileService profiles;
    private final ApplicationService applications;

    public JobSearchService(JobCatalogService catalog, TalentProfileService profiles, ApplicationService applications) {
        this.catalog = catalog;
        this.profiles = profiles;
        this.applications = applications;
    }

    public SearchResult search(String accountId, Filters filters) {
        return search(accountId, filters, 0);
    }

    /**
     * Ranks and filters the postings, then returns one page of them starting at {@code offset}.
     * The counts per country, job family and employer each apply every other filter, so a country shows
     * how many postings you would really see after picking it with the visa, keyword and other choices you made.
     */
    public SearchResult search(String accountId, Filters filters, int offset) {
        TalentProfile profile = profiles.profile(accountId);
        Map<String, String> statuses = applications.statusesByJob(accountId);
        List<Job> jobs = catalog.recent();
        Map<String, JobFacts> facts = factsFor(jobs);
        JobMatcher.Skills skills = JobMatcher.Skills.of(profile);
        CareerPivot.Track pivot = CareerPivot.track(filters.pivot());
        // A career move keeps only the roles of that move, scored with the move's title rule.
        List<JobMatch> all = jobs.stream()
                .filter(job -> pivot == null || pivot.titleMatch(job.title()) != null)
                .map(job -> {
                    JobFacts f = facts.get(job.id());
                    return new JobMatch(view(job, f), JobMatcher.match(skills, job, f, pivot), statuses.get(job.id()));
                })
                .toList();
        // Once real postings are in, the invented sample postings step aside unless someone asks for them.
        boolean realJobs = all.stream().anyMatch(m -> !SAMPLE.equals(m.job().source()));
        if (realJobs && !SAMPLE.equals(filters.source()))
            all = all.stream().filter(m -> !SAMPLE.equals(m.job().source())).toList();
        List<JobMatch> matching = all.stream()
                .filter(filters::accepts)
                .sorted(Comparator.comparingInt((JobMatch m) -> m.match().score())
                        .reversed()
                        .thenComparing(m -> m.job().title()))
                .toList();
        int from = Math.clamp(offset, 0, matching.size());
        List<JobMatch> shown = matching.stream()
                .skip(from)
                .limit(filters.limit())
                .map(m -> new JobMatch(
                        m.job().withHiringProcess(facts.get(m.job().id()).hiringProcess()),
                        m.match(),
                        m.applicationStatus()))
                .toList();
        // Every country Harbor has postings for stays in the list, at 0 when the other filters hide all of them.
        Map<String, Long> countries = new java.util.TreeMap<>();
        all.stream()
                .map(m -> m.job().countryCode())
                .filter(java.util.Objects::nonNull)
                .forEach(code -> countries.put(code, 0L));
        countries.putAll(countBy(all, filters.withCountry(null), m -> m.job().countryCode()));
        Map<String, Long> categories =
                countBy(all, filters.withCategory(null), m -> m.job().category());
        Map<String, Long> companies =
                countBy(all, filters.withCompany(null), m -> m.job().companyId());
        return new SearchResult(
                shown,
                all.size(),
                countries,
                categories,
                JobCategories.orderedLabels(),
                profile.skills().isEmpty(),
                companies,
                matching.size(),
                from,
                pivot == null ? null : new PivotView(pivot.id(), pivot.label(), CareerPivot.translate(profile, pivot)));
    }

    /** One posting scored for this person (and career move, when given), or null when Harbor does not hold it. */
    public Scored score(String accountId, String jobId, String pivotId) {
        Job job = catalog.find(jobId);
        if (job == null) return null;
        TalentProfile profile = profiles.profile(accountId);
        JobFacts facts = JobFacts.of(job);
        CareerPivot.Track pivot = CareerPivot.track(pivotId);
        return new Scored(
                profile, job, facts, JobMatcher.match(JobMatcher.Skills.of(profile), job, facts, pivot), pivot);
    }

    public record Scored(
            TalentProfile profile, Job job, JobFacts facts, JobMatcher.Match match, CareerPivot.Track pivot) {}

    /** The career move a search used and what the person's skills show for it. */
    public record PivotView(String id, String label, List<CareerPivot.Bridge> translated) {}

    private static Map<String, Long> countBy(
            List<JobMatch> jobs, Filters filters, java.util.function.Function<JobMatch, String> key) {
        return jobs.stream()
                .filter(filters::accepts)
                .filter(m -> key.apply(m) != null)
                .collect(Collectors.groupingBy(key, java.util.TreeMap::new, Collectors.counting()));
    }

    static JobView view(Job job) {
        return view(job, JobCategories.category(job), JobCategories.languageNeed(job.description()));
    }

    private static JobView view(Job job, JobFacts facts) {
        return view(job, facts.category(), facts.language()).withWorkStyle(facts.workStyle());
    }

    private static JobView view(Job job, String category, JobCategories.LanguageNeed language) {
        return new JobView(
                job.id(),
                job.source(),
                job.title(),
                job.company(),
                job.countryCode(),
                Countries.name(job.countryCode()),
                job.location(),
                job.remote(),
                job.visaSignal(),
                job.description(),
                job.tags(),
                job.url(),
                job.postedAt(),
                category,
                language.need(),
                language.language(),
                job.companyId(),
                null,
                null);
    }

    /**
     * What each posting's text says, read once and kept while the posting stays the same. A posting that changes
     * (same id, new text) is read again; postings that left the catalog are dropped from the cache.
     */
    private Map<String, JobFacts> factsFor(List<Job> jobs) {
        Map<String, JobFacts> out = java.util.HashMap.newHashMap(jobs.size());
        for (Job job : jobs) {
            Read cached = read.get(job.id());
            if (cached == null || !cached.job().equals(job)) {
                cached = new Read(job, JobFacts.of(job));
                read.put(job.id(), cached);
            }
            out.put(job.id(), cached.facts());
        }
        if (read.size() > out.size()) read.keySet().retainAll(out.keySet());
        return out;
    }

    private record Read(Job job, JobFacts facts) {}

    private final Map<String, Read> read = new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * visa: ANY; SPONSORED (the posting says it sponsors); NO_PERMIT_NEEDED (the person can work there without one);
     * OPEN_TO_ME (no permit needed, or the posting offers sponsorship); NOT_RULED_OUT (hides postings that refuse sponsorship).
     * remote: ANY, REMOTE or ONSITE. source: ALL, SAMPLE or LIVE. category: ANY or a code from {@link JobCategories}.
     * language: ANY, or NO_LOCAL_REQUIRED to hide postings that require the local language.
     * pivot: empty, or a career move from {@link CareerPivot} (PRODUCT, ARCHITECTURE, ENGINEERING).
     */
    public record Filters(
            String q,
            String country,
            String remote,
            String visa,
            Integer minScore,
            String source,
            Integer max,
            String category,
            String language,
            String company,
            String pivot) {
        public Filters(
                String q,
                String country,
                String remote,
                String visa,
                Integer minScore,
                String source,
                Integer max,
                String category,
                String language,
                String company) {
            this(q, country, remote, visa, minScore, source, max, category, language, company, null);
        }

        public Filters(
                String q, String country, String remote, String visa, Integer minScore, String source, Integer max) {
            this(q, country, remote, visa, minScore, source, max, null, null, null, null);
        }

        public Filters(
                String q,
                String country,
                String remote,
                String visa,
                Integer minScore,
                String source,
                Integer max,
                String category,
                String language) {
            this(q, country, remote, visa, minScore, source, max, category, language, null, null);
        }

        Filters withCountry(String value) {
            return new Filters(q, value, remote, visa, minScore, source, max, category, language, company, pivot);
        }

        Filters withCategory(String value) {
            return new Filters(q, country, remote, visa, minScore, source, max, value, language, company, pivot);
        }

        Filters withCompany(String value) {
            return new Filters(q, country, remote, visa, minScore, source, max, category, language, value, pivot);
        }

        boolean accepts(JobMatch m) {
            JobView job = m.job();
            return keywordMatches(job)
                    && countryMatches(job)
                    && remoteMatches(job)
                    && visaMatches(job, m.match().workPermit())
                    && (minScore == null || m.match().score() >= minScore)
                    && sourceMatches(job)
                    && categoryMatches(job)
                    && languageMatches(job)
                    && (company == null
                            || company.isBlank()
                            || "ANY".equals(company)
                            || company.equals(job.companyId()));
        }

        private boolean categoryMatches(JobView job) {
            return category == null || category.isBlank() || "ANY".equals(category) || category.equals(job.category());
        }

        private boolean languageMatches(JobView job) {
            return !"NO_LOCAL_REQUIRED".equals(language) || !JobCategories.NEED_REQUIRED.equals(job.languageNeed());
        }

        private boolean keywordMatches(JobView job) {
            if (q == null || q.isBlank()) return true;
            String text = (job.title() + " " + job.company() + " " + String.join(" ", job.tags()) + " "
                            + job.description())
                    .toLowerCase(Locale.ROOT);
            return java.util.Arrays.stream(q.toLowerCase(Locale.ROOT).split("\\s+"))
                    .filter(w -> !w.isBlank())
                    .allMatch(text::contains);
        }

        private boolean countryMatches(JobView job) {
            if (country == null || country.isBlank() || "ANY".equals(country)) return true;
            return job.countryCode() != null
                    && List.of(country.toUpperCase(Locale.ROOT).split(",")).contains(job.countryCode());
        }

        private boolean remoteMatches(JobView job) {
            if ("REMOTE".equals(remote)) return job.remote();
            if ("ONSITE".equals(remote)) return !job.remote();
            return true;
        }

        private boolean visaMatches(JobView job, String permit) {
            boolean noPermitNeeded = NOT_NEEDED.equals(permit);
            boolean sponsored = OFFERED.equals(job.visaSignal());
            return switch (visa == null ? "ANY" : visa) {
                case "SPONSORED" -> sponsored;
                case "NO_PERMIT_NEEDED" -> noPermitNeeded;
                case "OPEN_TO_ME" -> noPermitNeeded || sponsored;
                case "NOT_RULED_OUT" -> noPermitNeeded || !"NOT_OFFERED".equals(job.visaSignal());
                default -> true;
            };
        }

        private boolean sourceMatches(JobView job) {
            boolean sample = SAMPLE.equals(job.source());
            if (SAMPLE.equals(source)) return sample;
            if ("LIVE".equals(source)) return !sample;
            return true;
        }

        int limit() {
            return max == null ? 100 : Math.clamp(max, 1, 200);
        }
    }

    public record JobView(
            String id,
            String source,
            String title,
            String company,
            String countryCode,
            String countryName,
            String location,
            boolean remote,
            String visaSignal,
            String description,
            List<String> tags,
            String url,
            Instant postedAt,
            String category,
            String languageNeed,
            String localLanguage,
            String companyId,
            HiringProcess hiringProcess,
            WorkStyle workStyle) {
        /** Reading the hiring steps costs a scan of the text, so it is done only for the postings shown. */
        JobView withHiringProcess() {
            return withHiringProcess(HiringProcess.read(description));
        }

        JobView withHiringProcess(HiringProcess process) {
            return new JobView(
                    id,
                    source,
                    title,
                    company,
                    countryCode,
                    countryName,
                    location,
                    remote,
                    visaSignal,
                    description,
                    tags,
                    url,
                    postedAt,
                    category,
                    languageNeed,
                    localLanguage,
                    companyId,
                    process,
                    workStyle);
        }

        JobView withWorkStyle(WorkStyle style) {
            return new JobView(
                    id,
                    source,
                    title,
                    company,
                    countryCode,
                    countryName,
                    location,
                    remote,
                    visaSignal,
                    description,
                    tags,
                    url,
                    postedAt,
                    category,
                    languageNeed,
                    localLanguage,
                    companyId,
                    hiringProcess,
                    style);
        }
    }

    public record JobMatch(JobView job, JobMatcher.Match match, String applicationStatus) {}

    /**
     * totalJobs counts every posting Harbor holds; matchedJobs those that pass the filters; jobs is one page of them from offset.
     * jobsByCountry, jobsByCategory and jobsByCompany each count with every filter except their own.
     * pivot is the career move used, with what the person's skills show for it, or null.
     */
    public record SearchResult(
            List<JobMatch> jobs,
            int totalJobs,
            Map<String, Long> jobsByCountry,
            Map<String, Long> jobsByCategory,
            Map<String, String> categoryLabels,
            boolean profileIsEmpty,
            Map<String, Long> jobsByCompany,
            int matchedJobs,
            int offset,
            PivotView pivot) {}
}
