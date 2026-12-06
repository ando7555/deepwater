package amber

import (
	"regexp"
	"strings"
	"unicode"
)

// The scam guard (AmberMessageGuard): plain rules, no AI, so no message leaves Deepwater to be checked.
// Links, phone numbers and emails open after both people wrote messagesBeforeContact messages each; money,
// investing and "move to another app" get a calm warning for the person who receives the message.
const messagesBeforeContact = 3

// Warning is one scam-guard warning.
type Warning struct{ Name, Text string }

var (
	warnMoney = Warning{"MONEY",
		"This message mentions money. Someone you have not met in person should never ask you for money, a loan or gift cards."}
	warnInvestment = Warning{"INVESTMENT",
		"This message mentions investing or crypto. \"Investment tips\" from a new match are one of the most common romance scams."}
	warnOtherApp = Warning{"OTHER_APP",
		"This message asks to move to another app. Scammers do this to leave Amber's safety tools behind. You can stay here as long as you like."}
)

var (
	linkRE  = regexp.MustCompile(`(?i)(https?://|www\.)\S+|\b[\w-]+\.(com|net|org|io|me|ly|link|xyz|pl|dk|de|eu|ru|cn)(/\S*)?\b`)
	emailRE = regexp.MustCompile(`[\w.+-]+@[\w-]+\.[\w.]+`)
	phoneRE = regexp.MustCompile(`\+?\d[\d\s().-]{6,}\d`)
	// Dates and times are taken out first, so planning a meeting never looks like a phone number.
	dateOrTimeRE = regexp.MustCompile(`\b\d{4}-\d{1,2}-\d{1,2}\b|\b\d{1,2}[./-]\d{1,2}[./-]\d{2,4}\b|\b\d{1,2}[:.]\d{2}\b`)
)

const phoneDigits = 8

type rule struct {
	warning Warning
	pattern *regexp.Regexp
}

var rules = []rule{
	{warnInvestment, words("crypto", "bitcoin", "btc", "usdt", "ethereum", "forex", `invest\w*`, "trading platform",
		`kryptowalut\w*`, `inwestyc\w*`, `inwestowa\w*`, `investering\w*`, `kryptovaluta\w*`, `investition\w*`, `krypto\w*`)},
	{warnMoney, words("money", "loan", "lend me", "bank transfer", "wire transfer", "western union", "moneygram", "paypal",
		"revolut", "gift ?cards?", "itunes card", "steam card", `send me \$?\d+`, `pieniądz\w*`, `pieniędz\w*`, `pożycz\w*`,
		`przelew\w*`, "blik", "karta podarunkowa", "kasa na", "penge", `låne\w*`, "lån", `overfør\w*`, "mobilepay", "gavekort",
		"geld", `überweis\w*`, `leih\w*`, `gutschein\w*`)},
	{warnOtherApp, words("whatsapp", "whats app", "telegram", "signal app", "on signal", "snapchat", "snap me", "kik", "wechat",
		"viber", "skype", "hangouts", "google chat", "line app", "instagram dm", "dm me", "text me", "napisz na", "skriv på",
		"schreib mir auf")},
}

// words builds a whole-word pattern. Go's RE2 engine has no lookbehind, so where Java writes (?<![\p{L}\d]) the
// Go pattern matches the start of the text or one non-letter, non-digit character instead. Only "is there a match"
// is asked, so consuming that character changes nothing.
func words(list ...string) *regexp.Regexp {
	return regexp.MustCompile(`(?i)(^|[^\p{L}\d])(` + strings.Join(list, "|") + `)($|[^\p{L}\d])`)
}

// HasContactDetails reports a link, an email address or a phone number (8 digits or more).
func HasContactDetails(s string) bool {
	if linkRE.MatchString(s) || emailRE.MatchString(s) {
		return true
	}
	for _, m := range phoneRE.FindAllString(dateOrTimeRE.ReplaceAllString(s, " "), -1) {
		n := 0
		for _, r := range m {
			if unicode.IsDigit(r) {
				n++
			}
		}
		if n >= phoneDigits {
			return true
		}
	}
	return false
}

// WarningFor returns the first warning that fits, or nil. Investment comes first: crypto scams mention money too.
func WarningFor(s string) *Warning {
	if strings.TrimSpace(s) == "" {
		return nil
	}
	lower := strings.ToLower(s)
	for _, r := range rules {
		if r.pattern.MatchString(lower) {
			return &r.warning
		}
	}
	return nil
}
