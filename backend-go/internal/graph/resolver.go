// Package graph serves /graphql. The schema is the Java backend's schema.graphqls; gqlgen generated generated.go
// and models_gen.go from it, and this file holds the resolvers (Java: DeepwaterGraphQlController).
package graph

import (
	"context"
	"errors"
	"log/slog"
	"net/http"

	"github.com/99designs/gqlgen/graphql"
	"github.com/99designs/gqlgen/graphql/handler"
	"github.com/99designs/gqlgen/graphql/handler/transport"
	"github.com/vektah/gqlparser/v2/gqlerror"

	"github.com/ando7555/deepwater/backend-go/internal/echo"
	"github.com/ando7555/deepwater/backend-go/internal/platform"
	"github.com/ando7555/deepwater/backend-go/internal/web"
)

// Resolver holds the services the resolvers call.
type Resolver struct {
	Echo     *echo.Service
	Cards    *echo.Cards
	Course   *echo.Course
	Platform *platform.Service
	Profiles *platform.Profiles
}

// Handler serves GraphQL over HTTP POST (and GET). Errors carry the person-facing message only.
func Handler(r *Resolver) http.Handler {
	srv := handler.New(NewExecutableSchema(Config{Resolvers: r}))
	srv.AddTransport(transport.GET{})
	srv.AddTransport(transport.POST{})
	srv.SetErrorPresenter(func(ctx context.Context, err error) *gqlerror.Error {
		var e *web.Error
		if errors.As(err, &e) {
			gerr := graphql.DefaultErrorPresenter(ctx, err)
			gerr.Message = e.Detail
			return gerr
		}
		var already *gqlerror.Error
		if errors.As(err, &already) && already.Err == nil {
			return already // a validation error in the query itself
		}
		slog.ErrorContext(ctx, "graphql resolver failed", "error", err)
		gerr := graphql.DefaultErrorPresenter(ctx, err)
		gerr.Message = "Request could not be completed."
		return gerr
	})
	srv.SetRecoverFunc(func(ctx context.Context, p any) error {
		slog.ErrorContext(ctx, "graphql panic", "panic", p)
		return errors.New("internal error")
	})
	return srv
}

// account is the signed-in account id or an "Unauthorized" error, like platform.requireAccount.
func account(ctx context.Context) (string, error) {
	if a := web.AccountFrom(ctx); a != nil {
		return a.ID, nil
	}
	return "", &web.Error{Status: 401, Detail: "Sign in to continue."}
}

func teacher(ctx context.Context) (string, error) {
	a := web.AccountFrom(ctx)
	if a == nil {
		return "", &web.Error{Status: 401, Detail: "Sign in to continue."}
	}
	if !a.Has(web.Teacher) {
		return "", web.Forbidden("Teacher access is not enabled for this account.")
	}
	return a.ID, nil
}

func (r *Resolver) Mutation() MutationResolver { return &mutationResolver{r} }
func (r *Resolver) Query() QueryResolver       { return &queryResolver{r} }

type mutationResolver struct{ *Resolver }
type queryResolver struct{ *Resolver }

func (r *queryResolver) MyProfile(ctx context.Context) (*platform.PersonProfile, error) {
	id, err := account(ctx)
	if err != nil {
		return nil, err
	}
	return r.Profiles.Profile(ctx, id)
}

func (r *mutationResolver) UpdateMyProfile(ctx context.Context, input platform.PersonProfileInput) (*platform.PersonProfile, error) {
	id, err := account(ctx)
	if err != nil {
		return nil, err
	}
	return r.Profiles.Update(ctx, id, input)
}

func (r *queryResolver) EchoHome(ctx context.Context) (*echo.EchoHome, error) {
	id := ""
	if a := web.AccountFrom(ctx); a != nil {
		id = a.ID
	}
	return r.Echo.Home(ctx, id)
}

func (r *mutationResolver) StartEcho(ctx context.Context, goal, languageCode, selfReportedLevel string) (*echo.EchoHome, error) {
	id, err := account(ctx)
	if err != nil {
		return nil, err
	}
	return r.Echo.Start(ctx, id, goal, languageCode, selfReportedLevel)
}

func (r *mutationResolver) ChooseEchoLanguage(ctx context.Context, languageCode string) (*echo.EchoHome, error) {
	id, err := account(ctx)
	if err != nil {
		return nil, err
	}
	return r.Echo.ChooseLanguage(ctx, id, languageCode)
}

func (r *mutationResolver) SubmitEchoPractice(ctx context.Context, exerciseID, answer string, transferSelfCheck *bool) (*echo.PracticeResult, error) {
	id, err := account(ctx)
	if err != nil {
		return nil, err
	}
	return r.Echo.Practice(ctx, id, exerciseID, answer, transferSelfCheck)
}

func (r *mutationResolver) SubmitEchoAudioEvidence(ctx context.Context, lessonID, taskType, answer string, transcriptUsed bool, confidence int) (*echo.AudioPracticeResult, error) {
	id, err := account(ctx)
	if err != nil {
		return nil, err
	}
	return r.Echo.AudioEvidence(ctx, id, lessonID, taskType, answer, transcriptUsed, confidence)
}

func (r *queryResolver) TeacherLessons(ctx context.Context) ([]echo.TeacherLesson, error) {
	if _, err := teacher(ctx); err != nil {
		return nil, err
	}
	return r.Echo.TeacherLessons(ctx)
}

func (r *mutationResolver) SaveEchoLessonDraft(ctx context.Context, input echo.LessonDraft) (*echo.TeacherLesson, error) {
	id, err := teacher(ctx)
	if err != nil {
		return nil, err
	}
	return r.Echo.SaveDraft(ctx, id, input)
}

func (r *mutationResolver) PublishEchoLesson(ctx context.Context, lessonID string) (*echo.TeacherLesson, error) {
	id, err := teacher(ctx)
	if err != nil {
		return nil, err
	}
	return r.Echo.Publish(ctx, id, lessonID)
}

func (r *mutationResolver) UnpublishEchoLesson(ctx context.Context, lessonID string) (*echo.TeacherLesson, error) {
	if _, err := teacher(ctx); err != nil {
		return nil, err
	}
	return r.Echo.Unpublish(ctx, lessonID)
}

func (r *queryResolver) EchoCourseOwner(ctx context.Context) (bool, error) {
	return web.AccountFrom(ctx).Has(web.Teacher), nil
}

func (r *mutationResolver) PublishEchoLevel(ctx context.Context, languageCode, band string) (*echo.LevelPublished, error) {
	id, err := teacher(ctx)
	if err != nil {
		return nil, err
	}
	return r.Course.PublishLevel(ctx, id, languageCode, band)
}

func (r *mutationResolver) ImportEchoLessonFile(ctx context.Context, content string) (*echo.LessonImport, error) {
	id, err := teacher(ctx)
	if err != nil {
		return nil, err
	}
	return r.Course.ImportLessonFile(ctx, id, content)
}

func (r *queryResolver) EchoCards(ctx context.Context) ([]echo.EchoCard, error) {
	id, err := account(ctx)
	if err != nil {
		return nil, err
	}
	return r.Cards.List(ctx, id)
}

func (r *mutationResolver) SaveEchoCard(ctx context.Context, front, back string, lessonID *string) (*echo.EchoCard, error) {
	id, err := account(ctx)
	if err != nil {
		return nil, err
	}
	return r.Cards.Save(ctx, id, front, back, lessonID)
}

func (r *mutationResolver) SaveEchoCards(ctx context.Context, cards []echo.CardInput) ([]echo.EchoCard, error) {
	id, err := account(ctx)
	if err != nil {
		return nil, err
	}
	return r.Cards.SaveAll(ctx, id, cards)
}

func (r *mutationResolver) ReviewEchoCard(ctx context.Context, cardID string, knewIt *bool, grade *CardGrade, answer *string) (*echo.EchoCard, error) {
	id, err := account(ctx)
	if err != nil {
		return nil, err
	}
	if grade == nil && knewIt == nil {
		return nil, web.BadRequest("Say how the review went.")
	}
	resolved := echo.Missed
	switch {
	case grade != nil:
		resolved = echo.Grade(*grade)
	case *knewIt:
		resolved = echo.Knew
	}
	return r.Cards.Review(ctx, id, cardID, resolved, answer)
}

func (r *mutationResolver) DeleteEchoCard(ctx context.Context, cardID string) (bool, error) {
	id, err := account(ctx)
	if err != nil {
		return false, err
	}
	return r.Cards.Delete(ctx, id, cardID)
}
