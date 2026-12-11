// Package echo is the language course: lessons a teacher publishes, practice with a simple mastery model, phrase
// cards on a Leitner schedule, and the course seen as levels. Grading is rule-based; no AI decides a grade here.
package echo

// The types below are the GraphQL types of schema.graphqls. gqlgen binds them by field name.

type ExerciseOption struct {
	Key  string `json:"key"`
	Text string `json:"text"`
}

type Exercise struct {
	ID          string           `json:"id"`
	Position    int              `json:"position"`
	TaskType    string           `json:"taskType"`
	Prompt      string           `json:"prompt"`
	Options     []ExerciseOption `json:"options"`
	LastCorrect *bool            `json:"lastCorrect"`
}

type LessonCard struct {
	ID              string              `json:"id"`
	Title           string              `json:"title"`
	Level           string              `json:"level"`
	Topic           string              `json:"topic"`
	Objective       string              `json:"objective"`
	Explanation     string              `json:"explanation"`
	SourceReference string              `json:"sourceReference"`
	ContentStatus   string              `json:"contentStatus"`
	Mastery         float64             `json:"mastery"`
	Attempts        int                 `json:"attempts"`
	NextReviewAt    *string             `json:"nextReviewAt"`
	Due             bool                `json:"due"`
	Exercises       []Exercise          `json:"exercises"`
	Audio           *AudioLessonContent `json:"audio"`
}

type LearnerProfile struct {
	Goal              string `json:"goal"`
	SelfReportedLevel string `json:"selfReportedLevel"`
	LanguageCode      string `json:"languageCode"`
	DiagnosticScore   int    `json:"diagnosticScore"`
	StartingRoute     string `json:"startingRoute"`
}

type EchoHome struct {
	Onboarded                bool            `json:"onboarded"`
	Profile                  *LearnerProfile `json:"profile"`
	NextAction               string          `json:"nextAction"`
	Lessons                  []LessonCard    `json:"lessons"`
	TotalAttempts            int             `json:"totalAttempts"`
	CorrectAttempts          int             `json:"correctAttempts"`
	AudioAttempts            int             `json:"audioAttempts"`
	RecommendedAudioLessonID *string         `json:"recommendedAudioLessonId"`
	RecommendedAudioReason   string          `json:"recommendedAudioReason"`
}

// AudioLessonContent serves both EchoAudioLesson (learner) and TeacherAudioLesson (teacher) views.
type AudioLessonContent struct {
	MediaType             string  `json:"mediaType"`
	SourceTitle           string  `json:"sourceTitle"`
	Creator               string  `json:"creator"`
	SourceURL             string  `json:"sourceUrl"`
	PlaybackURL           *string `json:"playbackUrl"`
	EditorialBand         string  `json:"editorialBand"`
	TopicTags             string  `json:"topicTags"`
	SpeechRate            int     `json:"speechRate"`
	VocabularyDensity     int     `json:"vocabularyDensity"`
	IdiomDensity          int     `json:"idiomDensity"`
	PronunciationLoad     int     `json:"pronunciationLoad"`
	TopicFamiliarity      int     `json:"topicFamiliarity"`
	BeforeListeningPrompt string  `json:"beforeListeningPrompt"`
	GistPrompt            string  `json:"gistPrompt"`
	FocusPrompt           string  `json:"focusPrompt"`
	TranscriptAllowed     bool    `json:"transcriptAllowed"`
	TranscriptText        *string `json:"transcriptText"`
	RightsBasis           *string `json:"rightsBasis"`
	LinkAllowed           *bool   `json:"linkAllowed"`
	PlaybackAllowed       *bool   `json:"playbackAllowed"`
	RightsReference       *string `json:"rightsReference"`
	RightsExpiresAt       *string `json:"rightsExpiresAt"`
}

type TeacherExercise struct {
	Position          int              `json:"position"`
	TaskType          string           `json:"taskType"`
	Prompt            string           `json:"prompt"`
	ExpectedAnswer    *string          `json:"expectedAnswer"`
	AcceptedAnswers   []string         `json:"acceptedAnswers"`
	FeedbackCorrect   string           `json:"feedbackCorrect"`
	FeedbackIncorrect string           `json:"feedbackIncorrect"`
	Options           []ExerciseOption `json:"options"`
}

type TeacherLesson struct {
	ID              string              `json:"id"`
	LanguageCode    string              `json:"languageCode"`
	Title           string              `json:"title"`
	Level           string              `json:"level"`
	Topic           string              `json:"topic"`
	Objective       string              `json:"objective"`
	Explanation     string              `json:"explanation"`
	SourceReference string              `json:"sourceReference"`
	SkillKey        string              `json:"skillKey"`
	ReviewStatus    string              `json:"reviewStatus"`
	Version         int                 `json:"version"`
	RevisionOf      *string             `json:"revisionOf"`
	Exercises       []TeacherExercise   `json:"exercises"`
	Audio           *AudioLessonContent `json:"audio"`
}

type LessonDraft struct {
	RevisionOf      *string           `json:"revisionOf"`
	LanguageCode    string            `json:"languageCode"`
	Title           string            `json:"title"`
	Level           string            `json:"level"`
	Topic           string            `json:"topic"`
	Objective       string            `json:"objective"`
	Explanation     string            `json:"explanation"`
	SourceReference string            `json:"sourceReference"`
	SkillKey        string            `json:"skillKey"`
	SortOrder       *int              `json:"sortOrder"`
	Exercises       []ExerciseDraft   `json:"exercises"`
	Audio           *AudioLessonDraft `json:"audio"`
}

type ExerciseDraft struct {
	TaskType          string            `json:"taskType"`
	Prompt            string            `json:"prompt"`
	ExpectedAnswer    *string           `json:"expectedAnswer"`
	AcceptedAnswers   []string          `json:"acceptedAnswers"`
	FeedbackCorrect   *string           `json:"feedbackCorrect"`
	FeedbackIncorrect *string           `json:"feedbackIncorrect"`
	Options           []*ExerciseOption `json:"options"`
}

type AudioLessonDraft struct {
	MediaType             string  `json:"mediaType"`
	SourceTitle           string  `json:"sourceTitle"`
	Creator               string  `json:"creator"`
	SourceURL             string  `json:"sourceUrl"`
	PlaybackURL           *string `json:"playbackUrl"`
	EditorialBand         string  `json:"editorialBand"`
	TopicTags             string  `json:"topicTags"`
	SpeechRate            int     `json:"speechRate"`
	VocabularyDensity     int     `json:"vocabularyDensity"`
	IdiomDensity          int     `json:"idiomDensity"`
	PronunciationLoad     int     `json:"pronunciationLoad"`
	TopicFamiliarity      int     `json:"topicFamiliarity"`
	BeforeListeningPrompt string  `json:"beforeListeningPrompt"`
	GistPrompt            string  `json:"gistPrompt"`
	FocusPrompt           string  `json:"focusPrompt"`
	TranscriptText        *string `json:"transcriptText"`
	RightsBasis           string  `json:"rightsBasis"`
	LinkAllowed           bool    `json:"linkAllowed"`
	PlaybackAllowed       bool    `json:"playbackAllowed"`
	TranscriptAllowed     bool    `json:"transcriptAllowed"`
	RightsReference       string  `json:"rightsReference"`
	RightsExpiresAt       *string `json:"rightsExpiresAt"`
}

type PracticeResult struct {
	ExerciseID   string  `json:"exerciseId"`
	Answer       string  `json:"answer"`
	Graded       bool    `json:"graded"`
	Correct      *bool   `json:"correct"`
	Feedback     string  `json:"feedback"`
	Hint         *string `json:"hint"`
	Mastery      float64 `json:"mastery"`
	NextReviewAt *string `json:"nextReviewAt"`
	Transfer     bool    `json:"transfer"`
}

type AudioPracticeResult struct {
	Saved           bool   `json:"saved"`
	TaskType        string `json:"taskType"`
	TranscriptUsed  bool   `json:"transcriptUsed"`
	Confidence      int    `json:"confidence"`
	Feedback        string `json:"feedback"`
	NextTaskType    string `json:"nextTaskType"`
	RepeatSuggested bool   `json:"repeatSuggested"`
}

type EchoCard struct {
	ID           string  `json:"id"`
	Front        string  `json:"front"`
	Back         string  `json:"back"`
	LessonID     *string `json:"lessonId"`
	Box          int     `json:"box"`
	NextReviewAt string  `json:"nextReviewAt"`
	Due          bool    `json:"due"`
	MissCount    int     `json:"missCount"`
	LastMiss     *string `json:"lastMiss"`
}

type CardInput struct {
	Front string `json:"front"`
	Back  string `json:"back"`
}

type LevelPublished struct {
	Band      string   `json:"band"`
	Published int      `json:"published"`
	Titles    []string `json:"titles"`
}

type LessonImport struct {
	Saved  int      `json:"saved"`
	Titles []string `json:"titles"`
}
