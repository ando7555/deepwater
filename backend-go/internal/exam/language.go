package exam

import (
	"fmt"
	"regexp"
)

// Language is what the examiners need to know about an exam's language (Java: record ExamLanguage).
type Language struct {
	Code, Name      string
	Letters         *regexp.Regexp
	LetterShare     float64
	LinkingWords    map[string]bool
	FunctionWords   map[string]bool
	LinkingExamples string
	GrammarFocus    string
}

func set(words ...string) map[string]bool {
	m := make(map[string]bool, len(words))
	for _, w := range words {
		m[w] = true
	}
	return m
}

var languages = map[string]*Language{
	"pl": {"pl", "Polish", regexp.MustCompile("[ąćęłńóśźż]"), 0.12,
		set("że", "ponieważ", "bo", "ale", "więc", "dlatego", "który", "która", "które", "którym", "której", "kiedy", "jeśli",
			"jeżeli", "gdy", "chociaż", "choć", "oraz", "również", "natomiast", "żeby", "gdyby", "potem", "najpierw", "następnie",
			"jednak", "także", "zatem", "przede"),
		set("nie", "się", "jest", "że", "jak", "mam", "jestem", "ale", "mnie", "moja", "mój", "moje", "bardzo", "czy", "też", "lub",
			"albo", "dla", "już", "tak", "będzie", "który", "która", "które", "oraz", "przez", "mieszkam", "lubię"),
		"bo, ponieważ, dlatego, ale, który, kiedy",
		"cases, verb forms, aspect and agreement"},
	"da": {"da", "Danish", regexp.MustCompile("[æøå]"), 0.08,
		set("fordi", "derfor", "hvis", "når", "som", "selvom", "da", "først", "bagefter", "derefter", "desuden", "også", "mens",
			"dog", "alligevel", "nemlig", "derudover", "endelig", "samtidig", "eftersom", "hvorimod", "imidlertid", "både",
			"hverken", "eller", "så", "men"),
		set("ikke", "jeg", "og", "er", "det", "der", "har", "af", "på", "et", "vi", "mig", "min", "mit", "mine", "meget", "også",
			"fordi", "som", "skal", "være", "eller", "hvis", "når", "hvor", "hvad", "gerne", "godt", "bliver", "kan", "vil", "jo"),
		"fordi, derfor, men, som, når, selvom",
		"word order (inversion after an opening adverb and the place of ikke), verb tenses, noun gender and definite forms, " +
			"and adjective endings"},
	"de": {"de", "German", regexp.MustCompile("[äöüß]"), 0.10,
		set("weil", "denn", "deshalb", "darum", "deswegen", "aber", "obwohl", "wenn", "als", "dass", "damit", "trotzdem",
			"außerdem", "zuerst", "dann", "danach", "schließlich", "sondern", "jedoch", "nachdem", "während", "bevor", "ob",
			"sowohl", "einerseits", "andererseits"),
		set("nicht", "ich", "und", "ist", "das", "der", "ein", "eine", "mit", "auf", "für", "sich", "auch", "sehr", "mein", "meine",
			"wir", "habe", "bin", "wird", "dass", "oder", "aber", "nach", "bei", "von", "zur", "gerne", "möchte", "kann", "keine",
			"schon", "noch", "ihnen", "mich", "mir", "dich"),
		"weil, deshalb, aber, obwohl, wenn, dass",
		"case endings (nominative, accusative, dative), verb position (verb second, and the verb at the end of a " +
			"subordinate clause), separable verbs, and adjective endings"},
}

// LanguageOf returns the rules for "pl", "da" or "de".
func LanguageOf(code string) (*Language, error) {
	l, ok := languages[code]
	if !ok {
		return nil, fmt.Errorf("no exam rules for language %s", code)
	}
	return l, nil
}
