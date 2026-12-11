package amber

import (
	"slices"
	"strings"
	"testing"
)

// Ported from the Java AmberMessageGuardTest and AmberRulesTest, with the same inputs and expected answers.

func TestContactDetailsAreLinksEmailsAndPhonesButNotDatesOrTimes(t *testing.T) {
	cases := []struct {
		msg  string
		want bool
	}{
		{"look at https://example.com/x", true},
		{"www.something.dk", true},
		{"my site is mypage.xyz", true},
		{"write to anna.k@mail.com", true},
		{"call +45 12 34 56 78", true},
		{"mój numer 512-345-678", true},
		{"Shall we meet on 2026-12-05 at 19:30?", false},
		{"5.12.2026 o 18.00 pasuje?", false},
		{"I have 2 cats and 1 dog. Me too!", false},
		{"I ran 10 km in 55 minutes", false},
	}
	for _, c := range cases {
		if got := HasContactDetails(c.msg); got != c.want {
			t.Errorf("HasContactDetails(%q) = %v, want %v", c.msg, got, c.want)
		}
	}
}

func TestWarningsCoverMoneyInvestingAndOtherAppsInFourLanguages(t *testing.T) {
	cases := []struct{ msg, want string }{
		{"Could you lend me some money until Friday?", "MONEY"},
		{"Mogę prosić o przelew? Oddam jutro", "MONEY"},
		{"Kan du sende penge via MobilePay?", "MONEY"},
		{"Kannst du mir Geld leihen?", "MONEY"},
		{"Buy me a gift card please", "MONEY"},
		{"My uncle taught me crypto trading, I can show you", "INVESTMENT"},
		{"Zarabiam na kryptowalutach", "INVESTMENT"},
		{"Invest in bitcoin with me, we send money later", "INVESTMENT"},
		{"Let's continue on WhatsApp, I'm rarely here", "OTHER_APP"},
		{"Do you have Telegram?", "OTHER_APP"},
		{"Hi! How was your Danish lesson today?", ""},
		{"I love signals from the sea, and moneyless trips", ""},
		{"", ""},
	}
	for _, c := range cases {
		got := ""
		if w := WarningFor(c.msg); w != nil {
			got = w.Name
		}
		if got != c.want {
			t.Errorf("WarningFor(%q) = %q, want %q", c.msg, got, c.want)
		}
	}
}

var anna = Facts{Intents: []Intent{Dating}, Area: "Copenhagen", Interests: []string{"Hiking", "Jazz", "Cooking"}}

func TestSuggestionListsEveryReasonInPlainWords(t *testing.T) {
	mia := Facts{Intents: []Intent{Dating, Friends}, Area: " copenhagen ", Interests: []string{"jazz", "Photography", "hiking"}}
	m := MatchOf(anna, mia)
	want := []string{"You are both looking for dating", "You both chose Copenhagen", "2 shared interests: hiking, jazz"}
	if !m.Eligible() || !slices.Equal(m.Reasons, want) {
		t.Fatalf("reasons = %q, want %q", m.Reasons, want)
	}
}

func TestNoSharedIntentMeansNoSuggestion(t *testing.T) {
	m := MatchOf(anna, Facts{Intents: []Intent{Friends}, Area: "Copenhagen", Interests: []string{"Hiking", "Jazz", "Cooking"}})
	if m.Eligible() || len(m.Reasons) != 0 {
		t.Fatalf("got eligible=%v reasons=%q", m.Eligible(), m.Reasons)
	}
}

func TestMoreOverlapsComeFirstAreaBeforeInterests(t *testing.T) {
	sameArea := MatchOf(anna, Facts{Intents: []Intent{Dating}, Area: "Copenhagen", Interests: []string{"Jazz"}})
	elsewhere := MatchOf(anna, Facts{Intents: []Intent{Dating}, Area: "Malmö", Interests: []string{"Jazz", "Hiking", "Cooking"}})
	nothing := MatchOf(anna, Facts{Intents: []Intent{Dating}, Area: "Oslo"})
	list := []*Match{nothing, elsewhere, sameArea}
	slices.SortStableFunc(list, Compare)
	if list[0] != sameArea || list[1] != elsewhere || list[2] != nothing {
		t.Fatal("wrong order")
	}
}

func TestInterestsAreTrimmedDeduplicatedAndLimited(t *testing.T) {
	got, err := CleanInterests([]string{" Board  games ", "board games", "", "Jazz"})
	if err != nil || !slices.Equal(got, []string{"Board games", "Jazz"}) {
		t.Fatalf("got %q, %v", got, err)
	}
	if _, err := CleanInterests([]string{"a,b"}); err == nil || !strings.Contains(err.Error(), "without commas") {
		t.Fatalf("comma: %v", err)
	}
	many := make([]string, 13)
	for i := range many {
		many[i] = "i" + string(rune('a'+i))
	}
	if _, err := CleanInterests(many); err == nil || !strings.Contains(err.Error(), "up to 12") {
		t.Fatalf("13 interests: %v", err)
	}
}

func TestNewInTownLinksPeopleWhoWillLiveInTheSameCity(t *testing.T) {
	mover := Facts{Intents: []Intent{Friends, Language}, Area: "Warsaw", MovingTo: "Copenhagen"}
	local := Facts{Intents: []Intent{Language}, Area: " copenhagen"}
	otherMover := Facts{Intents: []Intent{Friends}, Area: "Kraków", MovingTo: "COPENHAGEN"}
	elsewhere := Facts{Intents: []Intent{Friends}, Area: "Oslo", Interests: []string{"Jazz"}}

	want := []string{"You are both looking for a language partner", "Lives in Copenhagen, where you are moving"}
	if got := MatchOf(mover, local).Reasons; !slices.Equal(got, want) {
		t.Errorf("mover vs local = %q", got)
	}
	if got := MatchOf(local, mover).Reasons; !slices.Contains(got, "Is moving to copenhagen, where you live") {
		t.Errorf("local vs mover = %q", got)
	}
	if got := MatchOf(mover, otherMover).Reasons; !slices.Contains(got, "You are both moving to Copenhagen") {
		t.Errorf("two movers = %q", got)
	}
	if Compare(MatchOf(mover, otherMover), MatchOf(mover, elsewhere)) >= 0 {
		t.Error("a shared move should rank before a shared interest elsewhere")
	}
	if MatchOf(Facts{Intents: []Intent{Dating}, Area: "Warsaw", MovingTo: "Copenhagen"}, local).Eligible() {
		t.Error("moving is a reason, never a filter")
	}
}
