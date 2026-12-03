package com.deepwater.amber;

import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Amber's scam guard: plain rules, no AI, so no message ever leaves Deepwater to be checked.
 *
 * <p>Two rules, chosen from how romance scams usually run (fast move to another app, then money or "investment"):
 * <ol>
 *   <li>Links, phone numbers and email addresses can be sent only after both people have written
 *       {@value #MESSAGES_BEFORE_CONTACT} messages each. It slows down anyone who wants to pull a person off Amber at once.</li>
 *   <li>A message that mentions money, crypto or investing, or asks to move to another app, is delivered, but the
 *       person who receives it sees a short, calm warning next to it. The sender is not told.</li>
 * </ol>
 * The word lists cover English, Polish, Danish and German, the languages Deepwater teaches. They will miss things and
 * will sometimes warn about an innocent message; the warning only informs, it never blocks or accuses.
 */
public final class AmberMessageGuard {
    private AmberMessageGuard() {}

    static final int MESSAGES_BEFORE_CONTACT = 3;

    public enum Warning {
        MONEY(
                "This message mentions money. Someone you have not met in person should never ask you for money, a loan or gift cards."),
        INVESTMENT(
                "This message mentions investing or crypto. \"Investment tips\" from a new match are one of the most common romance scams."),
        OTHER_APP(
                "This message asks to move to another app. Scammers do this to leave Amber's safety tools behind. You can stay here as long as you like.");

        public final String text;

        Warning(String text) {
            this.text = text;
        }
    }

    private static final Pattern LINK = Pattern.compile(
            "(https?://|www\\.)\\S+|\\b[\\w-]+\\.(com|net|org|io|me|ly|link|xyz|pl|dk|de|eu|ru|cn)(/\\S*)?\\b",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern EMAIL = Pattern.compile("[\\w.+-]+@[\\w-]+\\.[\\w.]+");
    /** Digits with spaces, dots, dashes, brackets and a leading +, as phone numbers are written; needs 8 digits or more. */
    private static final Pattern PHONE = Pattern.compile("\\+?\\d[\\d\\s().-]{6,}\\d");

    private static final int PHONE_DIGITS = 8;
    /** Dates and times ("2026-12-05", "5.12.2026", "19:30") are taken out first, so planning a meeting never looks like a number. */
    private static final Pattern DATE_OR_TIME = Pattern.compile(
            "\\b\\d{4}-\\d{1,2}-\\d{1,2}\\b|\\b\\d{1,2}[./-]\\d{1,2}[./-]\\d{2,4}\\b|\\b\\d{1,2}[:.]\\d{2}\\b");

    private static final List<Rule> RULES = List.of(
            new Rule(
                    Warning.INVESTMENT,
                    words(
                            "crypto",
                            "bitcoin",
                            "btc",
                            "usdt",
                            "ethereum",
                            "forex",
                            "invest\\w*",
                            "trading platform",
                            "kryptowalut\\w*",
                            "inwestyc\\w*",
                            "inwestowa\\w*",
                            "investering\\w*",
                            "kryptovaluta\\w*",
                            "investition\\w*",
                            "krypto\\w*")),
            new Rule(
                    Warning.MONEY,
                    words(
                            "money",
                            "loan",
                            "lend me",
                            "bank transfer",
                            "wire transfer",
                            "western union",
                            "moneygram",
                            "paypal",
                            "revolut",
                            "gift ?cards?",
                            "itunes card",
                            "steam card",
                            "send me \\$?\\d+",
                            "pieniądz\\w*",
                            "pieniędz\\w*",
                            "pożycz\\w*",
                            "przelew\\w*",
                            "blik",
                            "karta podarunkowa",
                            "kasa na",
                            "penge",
                            "låne\\w*",
                            "lån",
                            "overfør\\w*",
                            "mobilepay",
                            "gavekort",
                            "geld",
                            "überweis\\w*",
                            "leih\\w*",
                            "gutschein\\w*")),
            new Rule(
                    Warning.OTHER_APP,
                    words(
                            "whatsapp",
                            "whats app",
                            "telegram",
                            "signal app",
                            "on signal",
                            "snapchat",
                            "snap me",
                            "kik",
                            "wechat",
                            "viber",
                            "skype",
                            "hangouts",
                            "google chat",
                            "line app",
                            "instagram dm",
                            "dm me",
                            "text me",
                            "napisz na",
                            "skriv på",
                            "schreib mir auf")));

    private record Rule(Warning warning, Pattern pattern) {}

    private static Pattern words(String... words) {
        return Pattern.compile(
                "(?<![\\p{L}\\d])(" + String.join("|", words) + ")(?![\\p{L}\\d])",
                Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    }

    /** True when the text holds a link, an email address or a phone number. */
    public static boolean hasContactDetails(String text) {
        if (text == null) return false;
        if (LINK.matcher(text).find() || EMAIL.matcher(text).find()) return true;
        var phone = PHONE.matcher(DATE_OR_TIME.matcher(text).replaceAll(" "));
        while (phone.find())
            if (phone.group().chars().filter(Character::isDigit).count() >= PHONE_DIGITS) return true;
        return false;
    }

    /** The first warning that fits, or null. Investment comes first: crypto scams usually mention money too. */
    public static Warning warningFor(String text) {
        if (text == null || text.isBlank()) return null;
        String lower = text.toLowerCase(Locale.ROOT);
        for (Rule rule : RULES) if (rule.pattern.matcher(lower).find()) return rule.warning;
        return null;
    }
}
