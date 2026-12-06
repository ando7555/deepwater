package exam

// Assessor marks the open answers of a practice exam (writing, and speaking as a transcript). Two implementations:
// the AI examiner on the Claude API, and a fixed rubric used without an API key or when the AI is unavailable.
type Assessor interface {
	Review(target Target, answers []OpenAnswer) (*Review, error)
}

const (
	markedByAI    = "AI"
	markedByRules = "RULES"
)

// Target is the exam being marked: language code, CEFR level and the real exam it is shaped like.
type Target struct {
	Language, Level, ExamName string
}

// OpenAnswer is one task and the learner's text. Kind is WRITING or SPEAKING.
type OpenAnswer struct {
	ItemID, Kind, Prompt string
	MinWords, MaxWords   int
	TopicWords           []string
	Text                 string
}

// ItemAssessment: Score 0-100 is the sum of four 0-25 criteria.
type ItemAssessment struct {
	Score       int          `json:"score"`
	Criteria    Criteria     `json:"criteria"`
	Level       string       `json:"level"`
	Summary     *string      `json:"summary"`
	Strengths   []string     `json:"strengths"`
	Corrections []Correction `json:"corrections"`
	Tips        []string     `json:"tips"`
	MarkedBy    string       `json:"markedBy"`
}

type Criteria struct {
	Task       int `json:"task"`
	Coherence  int `json:"coherence"`
	Vocabulary int `json:"vocabulary"`
	Grammar    int `json:"grammar"`
}

type Correction struct {
	Original    string  `json:"original"`
	Corrected   string  `json:"corrected"`
	Explanation *string `json:"explanation"`
}

// Review is the marks for every item it could mark, keyed by item id.
type Review struct {
	Items          map[string]ItemAssessment
	OverallLevel   *string
	OverallSummary *string
	MarkedBy       string
}
