package com.deepwater.platform.story;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * The story reader that always works, with no AI: looks for keywords (English first, with common Polish, Danish,
 * German and Spanish words) and maps them onto the fixed {@link StorySignals} vocabulary. It never guesses beyond a
 * matched word, so a story without known words gives empty signals rather than invented ones.
 */
public final class RuleStoryReader implements StoryReader {
    private static final Map<String, List<String>> TRAITS = new LinkedHashMap<>();
    private static final Map<String, List<String>> LIFE_EVENTS = new LinkedHashMap<>();
    private static final Map<String, List<String>> OCCASIONS = new LinkedHashMap<>();
    private static final Map<String, List<String>> PROFESSIONS = new LinkedHashMap<>();
    private static final Map<String, List<String>> STYLE = new LinkedHashMap<>();
    private static final Map<String, List<String>> SKILLS = new LinkedHashMap<>();

    static {
        TRAITS.put(
                "charisma",
                List.of("charisma", "charismatic", "lead people", "inspire*", "public speaking", "on stage"));
        TRAITS.put(
                "ambition",
                List.of(
                        "ambition",
                        "ambitious*",
                        "goal*",
                        "dream*",
                        "promotion*",
                        "my own business",
                        "work hard",
                        "marzen*",
                        "ziel",
                        "traum",
                        "drøm*",
                        "sueño*",
                        "meta"));
        TRAITS.put(
                "humour",
                List.of(
                        "funny*", "laugh*", "joke*", "humour", "humor", "smiać*", "śmiać*", "griner*", "lachen", "reír",
                        "broma"));
        TRAITS.put(
                "empathy",
                List.of(
                        "help people*",
                        "helping",
                        "care for",
                        "caring*",
                        "listen",
                        "volunteer*",
                        "kind",
                        "pomagam",
                        "pomaga*",
                        "hjælpe",
                        "helfen",
                        "ayudar"));
        TRAITS.put(
                "curiosity",
                List.of(
                        "curious*",
                        "learn",
                        "learning",
                        "explore*",
                        "discover*",
                        "read",
                        "travel",
                        "uczę",
                        "lærer",
                        "lerne",
                        "aprendo",
                        "aprender"));

        LIFE_EVENTS.put(
                "MOVED_COUNTRY",
                List.of(
                        "moved to",
                        "moving to",
                        "new country",
                        "abroad",
                        "emigrat*",
                        "immigra*",
                        "przeprowadzi*",
                        "flyttede",
                        "flytter",
                        "umgezogen",
                        "me mudé",
                        "mudarme"));
        LIFE_EVENTS.put(
                "NEW_JOB",
                List.of(
                        "new job",
                        "got the job",
                        "first day at work",
                        "hired*",
                        "nowa praca",
                        "nyt job",
                        "neuen job",
                        "nuevo trabajo"));
        LIFE_EVENTS.put(
                "LOST_JOB",
                List.of(
                        "lost my job",
                        "laid off",
                        "fired",
                        "unemployed",
                        "straciłem pracę",
                        "fyret",
                        "arbeitslos",
                        "perdí mi trabajo"));
        LIFE_EVENTS.put(
                "GRADUATION",
                List.of(
                        "graduat*",
                        "finished my studies",
                        "my degree",
                        "diploma",
                        "obrona",
                        "dimission",
                        "abschluss",
                        "graduación"));
        LIFE_EVENTS.put("WEDDING", List.of("wedding*", "married*", "engaged*", "ślub", "bryllup", "hochzeit", "boda"));
        LIFE_EVENTS.put(
                "NEW_BABY",
                List.of(
                        "baby",
                        "became a mother",
                        "became a father",
                        "pregnant",
                        "dziecko",
                        "barn",
                        "schwanger",
                        "bebé"));
        LIFE_EVENTS.put(
                "STARTED_BUSINESS",
                List.of(
                        "my own business",
                        "started a company",
                        "founded*",
                        "startup",
                        "own company",
                        "firmę",
                        "virksomhed",
                        "gegründet",
                        "mi empresa"));
        LIFE_EVENTS.put(
                "LEARNING_LANGUAGE",
                List.of(
                        "learning danish",
                        "learning polish",
                        "learning german",
                        "learning spanish",
                        "learn the language",
                        "language course",
                        "uczę się",
                        "lærer dansk",
                        "lerne deutsch",
                        "aprendo español"));
        LIFE_EVENTS.put(
                "LOSS", List.of("passed away", "died", "funeral", "lost my", "zmarł", "døde", "gestorben", "falleció"));
        LIFE_EVENTS.put(
                "TRAVEL",
                List.of("trip*", "travelled", "traveled", "journey*", "backpack", "podróż", "rejse", "reise", "viaje"));

        OCCASIONS.put("GRADUATION", List.of("graduation", "graduat*", "diploma", "graduación", "abschlussfeier"));
        OCCASIONS.put("WEDDING", List.of("wedding", "ślub", "bryllup", "hochzeit", "boda"));
        OCCASIONS.put(
                "JOB_INTERVIEW",
                List.of("interview*", "rozmowa kwalifikacyjna", "jobsamtale", "vorstellungsgespräch", "entrevista"));
        OCCASIONS.put("FIRST_DATE", List.of("first date", "a date", "randka", "date night", "cita"));
        OCCASIONS.put("PARTY", List.of("party*", "birthday*", "celebrate*", "impreza", "fest*", "feiern*", "fiesta"));
        OCCASIONS.put("TRAVEL", List.of("trip", "holiday", "vacation", "flight", "podróż", "rejse", "urlaub", "viaje"));
        OCCASIONS.put(
                "WORK", List.of("office*", "first day at work", "meeting*", "biuro", "kontor", "büro", "oficina"));

        PROFESSIONS.put(
                "software developer",
                List.of(
                        "developer*",
                        "programmer*",
                        "software engineer",
                        "coder",
                        "programista",
                        "udvikler",
                        "entwickler",
                        "programador"));
        PROFESSIONS.put("nurse", List.of("nurse*", "pielęgniarka", "sygeplejerske", "krankenschwester", "enfermera"));
        PROFESSIONS.put("doctor", List.of("doctor", "physician", "lekarz", "læge", "arzt", "ärztin", "médico"));
        PROFESSIONS.put("teacher", List.of("teacher*", "nauczyciel", "lærer på", "lehrer", "profesor"));
        PROFESSIONS.put("chef", List.of("chef", "cook in", "kucharz", "kok", "koch", "cocinero"));
        PROFESSIONS.put("designer", List.of("designer*", "projektant", "diseñador"));
        PROFESSIONS.put("engineer", List.of("engineer*", "inżynier", "ingeniør", "ingenieur", "ingeniero"));
        PROFESSIONS.put(
                "accountant", List.of("accountant", "księgowa", "księgowy", "revisor", "buchhalter", "contable"));
        PROFESSIONS.put("driver", List.of("driver*", "kierowca", "chauffør", "fahrer", "conductor"));
        PROFESSIONS.put("student", List.of("student*", "studying*", "studiuję", "studerer", "studiere", "estudiante"));
        PROFESSIONS.put("sales", List.of("salesperson", "sales", "sprzedawca", "sælger", "verkäufer", "vendedor"));
        PROFESSIONS.put("electrician", List.of("electrician", "elektryk", "elektriker", "electricista"));
        PROFESSIONS.put("carer", List.of("caregiver", "carer", "opiekun", "plejer", "pfleger", "cuidador"));

        STYLE.put("elegant", List.of("elegant", "classy", "eleganck*", "elegante"));
        STYLE.put("calm", List.of("calm*", "relaxed*", "simple", "quiet", "spokoj*", "rolig", "ruhig", "tranquil"));
        STYLE.put("bold", List.of("bold*", "colourful", "colorful", "bright*", "kolorow*", "farverig", "bunt"));
        STYLE.put("confident", List.of("confident", "proud*", "pewn*", "stolt", "stolz", "orgullos*"));
        STYLE.put("playful", List.of("playful", "fun", "dance", "zabaw*", "sjov", "spaß", "divertid*"));
        STYLE.put("cosy", List.of("cosy", "cozy", "warm", "hygge", "gemütlich"));

        SKILLS.put("teamwork", List.of("team", "together with", "zespoł*", "hold", "mannschaft", "equipo"));
        SKILLS.put("customer service", List.of("customers*", "clients*", "klient*", "kunder", "kunden", "clientes"));
        SKILLS.put("project management", List.of("project*", "projekt", "proyecto"));
        SKILLS.put(
                "leadership", List.of("lead a team", "led a team", "manager", "kierownik", "leder", "leiter", "jefe"));
        SKILLS.put("teaching", List.of("teach*", "uczę innych", "underviser", "unterrichte", "enseño"));
        SKILLS.put("cooking", List.of("cook*", "gotuję", "laver mad", "koche", "cocino"));
        SKILLS.put("java", List.of("java"));
        SKILLS.put("python", List.of("python"));
        SKILLS.put("languages", List.of("speak three", "speak four", "multilingual", "languages"));
    }

    @Override
    public boolean available() {
        return true;
    }

    @Override
    public String sharesWith() {
        return null;
    }

    @Override
    public StorySignals read(String text, String language) {
        String plain = normal(text);
        return StorySignals.clean(
                all(plain, TRAITS),
                first(plain, PROFESSIONS),
                first(plain, LIFE_EVENTS),
                first(plain, OCCASIONS),
                all(plain, STYLE),
                all(plain, SKILLS));
    }

    private static String first(String text, Map<String, List<String>> words) {
        List<String> all = all(text, words);
        return all.isEmpty() ? null : all.getFirst();
    }

    private static List<String> all(String text, Map<String, List<String>> words) {
        List<String> out = new ArrayList<>();
        words.forEach((code, keys) -> {
            if (keys.stream().anyMatch(key -> matches(text, normal(key)))) out.add(code);
        });
        return out;
    }

    /**
     * A keyword matches whole words only; a keyword ending in {@code *} is a stem and also matches longer words
     * ("graduat*" matches "graduated").
     */
    private static boolean matches(String text, String key) {
        boolean stem = key.endsWith("*");
        String word = stem ? key.substring(0, key.length() - 1) : key;
        return Pattern.compile("(?<![\\p{L}])" + Pattern.quote(word) + (stem ? "" : "(?![\\p{L}])"))
                .matcher(text)
                .find();
    }

    /** Lower case without accents, so "Śmiać" and "smiac" are the same word. */
    static String normal(String text) {
        if (text == null) return "";
        String lower = text.toLowerCase(Locale.ROOT)
                .replace('ł', 'l')
                .replace('ø', 'o')
                .replace('æ', 'a');
        return Normalizer.normalize(lower, Normalizer.Form.NFD).replaceAll("\\p{M}", "");
    }
}
