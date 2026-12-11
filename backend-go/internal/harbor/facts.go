package harbor

import (
	"hash/fnv"
	"strings"
	"sync"
)

// jobFacts is what Harbor reads from a posting's own text, independent of who is searching: job family,
// local-language need, catalog skills in the title and tags, catalog skills anywhere, and the hiring steps.
// It costs about 150 regular expressions per posting, so Search reads it once and keeps it until the posting
// changes (Java: JobFacts).
type jobFacts struct {
	category    string
	language    languageNeed
	titleSkills []string
	textSkills  map[string]bool
	hiring      *HiringProcess
}

func readFacts(j *Job) *jobFacts {
	tags := strings.Join(j.Tags, " ")
	text := map[string]bool{}
	for _, s := range findSkills(j.Title + "\n" + tags + "\n" + j.Description) {
		text[s] = true
	}
	return &jobFacts{category: category(j), language: languageNeedOf(j.Description),
		titleSkills: findSkills(j.Title + "\n" + tags), textSkills: text, hiring: readHiringProcess(j.Description)}
}

func fingerprint(j *Job) uint64 {
	h := fnv.New64a()
	for _, s := range []string{j.Title, strings.Join(j.Tags, ","), j.Description} {
		_, _ = h.Write([]byte(s))
		_, _ = h.Write([]byte{0})
	}
	return h.Sum64()
}

type cachedFacts struct {
	print uint64
	facts *jobFacts
}

// factsCache keeps the facts per posting id; a changed posting is read again, a removed one is forgotten.
type factsCache struct {
	mu   sync.Mutex
	read map[string]cachedFacts
}

func (c *factsCache) factsFor(jobs []*Job) map[string]*jobFacts {
	out := make(map[string]*jobFacts, len(jobs))
	var missing []*Job
	prints := make(map[string]uint64, len(jobs))
	c.mu.Lock()
	if c.read == nil {
		c.read = map[string]cachedFacts{}
	}
	for _, j := range jobs {
		p := fingerprint(j)
		prints[j.ID] = p
		if f, ok := c.read[j.ID]; ok && f.print == p {
			out[j.ID] = f.facts
		} else {
			missing = append(missing, j)
		}
	}
	c.mu.Unlock()
	fresh := make([]*jobFacts, len(missing)) // read outside the lock so other searches are not held up
	for i, j := range missing {
		fresh[i] = readFacts(j)
	}
	c.mu.Lock()
	defer c.mu.Unlock()
	for i, j := range missing {
		c.read[j.ID] = cachedFacts{prints[j.ID], fresh[i]}
		out[j.ID] = fresh[i]
	}
	if len(c.read) > len(out) {
		for id := range c.read {
			if out[id] == nil {
				delete(c.read, id)
			}
		}
	}
	return out
}

// profileSkills is the person's skills looked up once per search: each one's catalog name, or "" when unknown.
type profileSkills struct {
	canonical []string
	lower     map[string]bool
}

func skillsOf(p *TalentProfile) profileSkills {
	out := profileSkills{lower: map[string]bool{}}
	for _, s := range p.Skills {
		c := ""
		if knownSkill(s) {
			c = canonical(s)
		}
		out.canonical = append(out.canonical, c)
		out.lower[strings.ToLower(s)] = true
	}
	return out
}

func knownSkill(name string) bool {
	if strings.TrimSpace(name) == "" {
		return false
	}
	c := canonical(name)
	for _, s := range skillCatalog {
		if s.name == c {
			return true
		}
	}
	return false
}
