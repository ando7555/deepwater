import React, { useEffect, useMemo, useState } from 'react';
import { FOCUS_COUNTRIES, NORDICS_AND_SWISS, countryOptions, defaultVisaFilter, resultCountText, visibleCompanies } from './harborFilters.js';
import { API, restClient } from './app/http.js';
import { ErrorState, Icon, Loading, Notice, Tabs } from './ui/index.jsx';
import HarborMove from './HarborMove.jsx';
import { LIMITS, OPTIONS, tabsWith } from './app/content.js';
import { aiLabel, explanationPath, scoreParts, workStyleBadge, workStyleEvidence } from './harborExplain.js';

// Harbor: a talent profile from your CV, matched jobs with visa filters, and your own application tracker.

const harbor = restClient('/api/v1/harbor');

const STATUS_LABELS = { SAVED: 'Saved', APPLIED: 'Applied', INTERVIEW: 'Interview', OFFER: 'Offer', REJECTED: 'Rejected', WITHDRAWN: 'Withdrawn' };
const CITIZENSHIP = [
  ['UNKNOWN', 'Prefer not to say'], ['EU_EEA', 'EU / EEA citizen'], ['SWISS', 'Swiss citizen'], ['OTHER', 'Another citizenship (outside EU/EEA and Switzerland)'],
];
const VISA_FILTERS = [
  ['ANY', 'Any'], ['OPEN_TO_ME', 'Open to me (no permit needed, or sponsorship offered)'], ['SPONSORED', 'Posting offers visa sponsorship'],
  ['NO_PERMIT_NEEDED', 'I need no work permit'], ['NOT_RULED_OUT', 'Hide postings that refuse sponsorship'],
];
const VISA_BADGE = {
  OFFERED: ['good', 'Visa sponsorship offered'], NOT_OFFERED: ['warn', 'Says no visa sponsorship'], UNKNOWN: ['muted', 'Visa not mentioned'],
};
const LANGUAGE_BADGE = {
  REQUIRED: ['warn', language => `${language || 'Local language'} required`],
  PLUS: ['accent', language => `${language || 'Local language'} is a plus`],
  ENGLISH_OK: ['good', () => 'English is enough'],
};
const SOURCE_BADGE = { SAMPLE: ['sample', 'Sample posting'], ARBEITNOW: ['muted', 'Arbeitnow'], COMPANY: ['good', 'Real posting'] };

const logoUrl = companyId => `${API}/api/v1/harbor/companies/${encodeURIComponent(companyId)}/logo`;
const initials = name => (name || '?').split(/\s+/).filter(Boolean).slice(0, 2).map(word => word[0].toUpperCase()).join('');

/** The company's own logo, or its initials when there is none. */
function CompanyLogo({ companyId, name, small }) {
  const [failed, setFailed] = useState(!companyId);
  return <span className={`harbor-logo${small ? ' small' : ''}`} aria-hidden="true">
    {failed ? <span>{initials(name)}</span> : <img src={logoUrl(companyId)} alt="" loading="lazy" onError={() => setFailed(true)} />}
  </span>;
}

const PERMIT_BADGE = {
  NOT_NEEDED: ['good', 'No work permit needed'], NEEDED: ['warn', 'You need a work permit'], CHECK: ['muted', 'Check permit rules'],
};

export default function Harbor({ onOpenEcho }) {
  const [view, setView] = useState('move');
  const [profile, setProfile] = useState(null);
  const [sources, setSources] = useState(null);
  const [companies, setCompanies] = useState([]);
  const [error, setError] = useState('');

  const [loadError, setLoadError] = useState(null);

  function load() {
    setLoadError(null);
    Promise.all([harbor('/profile'), harbor('/sources')]).then(([p, s]) => {
      setProfile(p); setSources(s);
    }).catch(setLoadError);
    harbor('/companies').then(setCompanies).catch(() => setCompanies([]));
  }
  useEffect(load, []);

  if (!profile || !sources) return loadError ? <ErrorState title="Harbor didn’t load" error={loadError} onRetry={load} /> : <Loading label="Loading Harbor…" />;

  return <div className="harbor">
    <Tabs label="Harbor sections" value={view} onChange={setView} items={tabsWith('harbor')} />
    {error && <Notice tone="error" onDismiss={() => setError('')}>{error}</Notice>}
    {view === 'move' && <HarborMove onOpenJobs={() => setView('jobs')} onOpenEcho={onOpenEcho} />}
    {view === 'profile' && <StorySuggestion onSaved={next => { setProfile(next); setError(''); }} />}
    {view === 'profile' && <ProfileView profile={profile} sources={sources} onSaved={next => { setProfile(next); setError(''); }} onDone={() => setView('jobs')} />}
    {view === 'jobs' && <JobsView profile={profile} sources={sources} companies={companies} onSources={setSources} goToProfile={() => setView('profile')} />}
    {view === 'autoapply' && <AutoApplyView goToProfile={() => setView('profile')} />}
    {view === 'applications' && <ApplicationsView />}
  </div>;
}

/**
 * From "Your story", only when the person shares a story with Harbor: a job title, skills and a career story
 * paragraph. Nothing is saved until the person ticks what they want and confirms.
 */
function StorySuggestion({ onSaved }) {
  const [suggestion, setSuggestion] = useState(null);
  const [headline, setHeadline] = useState(true);
  const [skills, setSkills] = useState([]);
  const [story, setStory] = useState('');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  useEffect(() => {
    harbor('/story').then(next => {
      if (!next) return;
      setSuggestion(next); setSkills(next.skills); setStory(next.careerStory ?? ''); setHeadline(Boolean(next.profession));
    }).catch(() => setSuggestion(null));
  }, []);
  if (!suggestion) return null;

  async function confirm() {
    setBusy(true); setError('');
    try {
      onSaved(await harbor('/story/accept', { method: 'POST', body: {
        storyId: suggestion.storyId, headline: headline ? suggestion.profession : null, skills, careerStory: story.trim() || null,
      } }));
      setSuggestion(null);
    } catch (e) { setError(e.message); } finally { setBusy(false); }
  }
  async function dismiss() {
    try { await harbor(`/story/${suggestion.storyId}`, { method: 'DELETE' }); } finally { setSuggestion(null); }
  }

  return <section className="panel harbor-story" aria-labelledby="harbor-story-title">
    <h3 id="harbor-story-title"><Icon name="story" size={18} /> From your story</h3>
    {suggestion.profession && <label className="choice"><input type="checkbox" checked={headline} onChange={e => setHeadline(e.target.checked)} /><span>Headline: <b>{suggestion.profession}</b></span></label>}
    {suggestion.skills.length > 0 && <div className="harbor-chips">{suggestion.skills.map(skill => <label key={skill} className="choice"><input type="checkbox" checked={skills.includes(skill)}
      onChange={() => setSkills(current => current.includes(skill) ? current.filter(s => s !== skill) : [...current, skill])} /><span>{skill}</span></label>)}</div>}
    {suggestion.careerStory !== null && <label className="ui-field wide"><span className="ui-label">Career story for your CV</span>
      <textarea rows={3} maxLength={600} value={story} onChange={e => setStory(e.target.value)} /><small>Edit it or clear it.</small></label>}
    {error && <Notice tone="error">{error}</Notice>}
    <div className="harbor-story-actions">
      <button type="button" onClick={confirm} disabled={busy}>Add to profile</button>
      <button type="button" className="ui-button-quiet" onClick={dismiss}>Not now</button>
    </div>
  </section>;
}

function ProfileView({ profile, sources, onSaved, onDone }) {
  const [draft, setDraft] = useState(profile);
  const [pasting, setPasting] = useState(false);
  const [pasted, setPasted] = useState('');
  const [skill, setSkill] = useState('');
  const [busy, setBusy] = useState(false);
  const [message, setMessage] = useState('');
  const [error, setError] = useState('');
  useEffect(() => setDraft(profile), [profile]);
  const set = (key, value) => setDraft(current => ({ ...current, [key]: value }));

  async function run(action, done) {
    setBusy(true); setError(''); setMessage('');
    try { const next = await action(); onSaved(next); setMessage(done); } catch (e) { setError(e.message); } finally { setBusy(false); }
  }

  function upload(event) {
    const file = event.target.files?.[0];
    if (!file) return;
    const form = new FormData(); form.append('file', file);
    run(() => harbor('/cv', { method: 'POST', form }), `Read ${file.name}. Check what Harbor found below, fix anything wrong, then save.`);
    event.target.value = '';
  }

  function save(event) {
    event.preventDefault();
    run(() => harbor('/profile', { method: 'PUT', body: {
      headline: draft.headline, summary: draft.summary, skills: draft.skills, yearsExperience: draft.yearsExperience === '' ? null : draft.yearsExperience,
      languages: draft.languages, citizenship: draft.citizenship, targetCountries: draft.targetCountries, remotePreference: draft.remotePreference,
    } }), 'Profile saved. Your matches use it right away.');
  }

  function addSkill(event) {
    event.preventDefault();
    const clean = skill.trim();
    if (clean && !draft.skills.some(s => s.toLowerCase() === clean.toLowerCase())) set('skills', [...draft.skills, clean]);
    setSkill('');
  }

  const toggleCountry = code => set('targetCountries', draft.targetCountries.includes(code) ? draft.targetCountries.filter(c => c !== code) : [...draft.targetCountries, code]);
  const otherCountries = Object.entries(sources.countries).filter(([code]) => !FOCUS_COUNTRIES.includes(code));

  return <div className="harbor-grid">
    <section className="panel harbor-card">
      <p className="eyebrow">STEP 1 · YOUR CV</p>
      <h2>Upload your CV</h2>
      <p>PDF or plain text, up to 5 MB. Harbor reads it with fixed rules (no AI): role, years, skills, languages and your summary. Your CV stays private to your account and is deleted with it.</p>
      <label className="harbor-upload"><span>{busy ? 'Reading…' : profile.hasCv ? 'Upload a newer CV' : 'Choose a CV file'}</span>
        <input type="file" accept=".pdf,.txt,.md,application/pdf,text/plain" onChange={upload} disabled={busy} /></label>
      <button type="button" className="link" onClick={() => setPasting(!pasting)}>{pasting ? 'Hide' : 'Or paste the text instead'}</button>
      {pasting && <form className="harbor-paste" onSubmit={event => { event.preventDefault(); run(() => harbor('/cv/text', { method: 'POST', body: { text: pasted } }), 'Read your pasted CV. Check what Harbor found below.'); }}>
        <textarea value={pasted} onChange={event => setPasted(event.target.value)} placeholder="Paste your CV here" maxLength={LIMITS.harborCvText} required />
        <button disabled={busy}>Read this text</button>
      </form>}
      {profile.hasCv && <p className="harbor-cv-file">Current CV: <b>{profile.cvFileName}</b> · <button type="button" className="link" disabled={busy} onClick={() => run(() => harbor('/cv', { method: 'DELETE' }), 'Your CV file and its text are deleted. Your profile stays.')}>Delete my CV file</button></p>}
      {profile.cvCheck && <CvCheckCard check={profile.cvCheck} />}
      <div className="method-note"><b>What Harbor reads</b><p>Skills from a list of about 80 common ones, a role from the top of your CV, years from “8 years” or date ranges, and language names. Anything it misses, you add below.</p></div>
    </section>

    <form className="panel harbor-card harbor-profile" onSubmit={save}>
      <p className="eyebrow">STEP 2 · YOUR TALENT PROFILE</p>
      <h2>Check and correct it</h2>
      <label>Headline<input maxLength={LIMITS.harborHeadline} value={draft.headline || ''} onChange={e => set('headline', e.target.value)} placeholder="Senior Backend Engineer" /></label>
      <label>Years of experience<input type="number" min="0" max="60" value={draft.yearsExperience ?? ''} onChange={e => set('yearsExperience', e.target.value === '' ? '' : Number(e.target.value))} /></label>
      <div className="harbor-field"><span className="harbor-label">Skills <small>{draft.skills.length} · used for matching</small></span>
        <div className="harbor-chips">{draft.skills.map(s => <span className="harbor-chip" key={s}>{s}<button type="button" aria-label={`Remove ${s}`} onClick={() => set('skills', draft.skills.filter(x => x !== s))}>×</button></span>)}
          {!draft.skills.length && <small>No skills yet. Upload a CV or add them here.</small>}</div>
        <div className="harbor-inline"><input value={skill} onChange={e => setSkill(e.target.value)} placeholder="Add a skill, e.g. Camunda" maxLength={LIMITS.harborSkill} onKeyDown={e => { if (e.key === 'Enter') addSkill(e); }} /><button type="button" className="secondary" onClick={addSkill}>Add</button></div>
      </div>
      <label>Languages you speak<input value={draft.languages.join(', ')} onChange={e => set('languages', e.target.value.split(',').map(s => s.trimStart()))} placeholder="English, Danish" /></label>
      <label>Citizenship<select value={draft.citizenship} onChange={e => set('citizenship', e.target.value)}>{CITIZENSHIP.map(([v, l]) => <option key={v} value={v}>{l}</option>)}</select>
        <small>Only the group is stored, never your nationality. It decides whether you need a work permit.</small></label>
      <div className="harbor-field"><span className="harbor-label">Where do you want to work?</span>
        <div className="harbor-chips">{FOCUS_COUNTRIES.map(code => <label key={code} className={`harbor-toggle${draft.targetCountries.includes(code) ? ' on' : ''}`}><input type="checkbox" checked={draft.targetCountries.includes(code)} onChange={() => toggleCountry(code)} />{sources.countries[code]}</label>)}</div>
        <select value="" onChange={e => { if (e.target.value) toggleCountry(e.target.value); }} aria-label="Add another country"><option value="">Add another country…</option>{otherCountries.map(([code, name]) => <option key={code} value={code}>{name}{draft.targetCountries.includes(code) ? ' ✓' : ''}</option>)}</select>
        {draft.targetCountries.filter(c => !FOCUS_COUNTRIES.includes(c)).length > 0 && <div className="harbor-chips">{draft.targetCountries.filter(c => !FOCUS_COUNTRIES.includes(c)).map(c => <span className="harbor-chip" key={c}>{sources.countries[c] || c}<button type="button" aria-label={`Remove ${c}`} onClick={() => toggleCountry(c)}>×</button></span>)}</div>}
      </div>
      <label>Remote work<select value={draft.remotePreference} onChange={e => set('remotePreference', e.target.value)}>{OPTIONS.harborRemotePreference.map(option => <option key={option.value} value={option.value}>{option.label}</option>)}</select></label>
      <label>Summary<textarea maxLength={LIMITS.harborSummary} value={draft.summary || ''} onChange={e => set('summary', e.target.value)} /></label>
      <div className="harbor-actions"><button disabled={busy}>{busy ? 'Saving…' : 'Save my profile'}</button>{profile.skills.length > 0 && <button type="button" className="secondary" onClick={onDone}>See my matches →</button>}</div>
      {message && <Notice tone="good">{message}</Notice>}
      {error && <Notice tone="error">{error}</Notice>}
    </form>
  </div>;
}

function JobsView({ profile, sources, companies, onSources, goToProfile }) {
  const [filters, setFilters] = useState({ q: '', country: 'ANY', visa: defaultVisaFilter(profile.citizenship), remote: 'ANY', minScore: '', source: 'ALL', category: 'ANY', language: 'ANY', company: 'ANY', pivot: 'ANY' });
  const [result, setResult] = useState(null);
  const [more, setMore] = useState({ jobs: [], busy: false });
  const [error, setError] = useState('');
  const [refreshNote, setRefreshNote] = useState('');
  const set = (key, value) => setFilters(current => ({ ...current, [key]: value }));

  const query = useMemo(() => {
    const params = new URLSearchParams();
    Object.entries(filters).forEach(([key, value]) => { if (value !== '' && value !== 'ANY' && value !== 'ALL') params.set(key, value); });
    return params.toString();
  }, [filters]);

  async function load() {
    try { setResult(await harbor(`/jobs${query ? `?${query}` : ''}`)); setMore({ jobs: [], busy: false }); setError(''); } catch (e) { setError(e.message); }
  }

  async function showMore() {
    const offset = result.jobs.length + more.jobs.length;
    setMore(current => ({ ...current, busy: true }));
    try {
      const page = await harbor(`/jobs?${query ? `${query}&` : ''}offset=${offset}`);
      setMore(current => ({ jobs: [...current.jobs, ...page.jobs], busy: false }));
    } catch (e) { setMore(current => ({ ...current, busy: false })); setError(e.message); }
  }
  useEffect(() => { const timer = setTimeout(load, 200); return () => clearTimeout(timer); }, [query]);

  async function track(job, status) {
    try { await harbor(`/applications/${encodeURIComponent(job.id)}`, { method: 'PUT', body: { status } }); await load(); } catch (e) { setError(e.message); }
  }

  async function refresh() {
    try {
      const r = await harbor('/jobs/refresh', { method: 'POST' });
      setRefreshNote(r.message); onSources(await harbor('/sources')); await load();
    } catch (e) { setError(e.message); }
  }

  const guideCountries = filters.country === NORDICS_AND_SWISS ? FOCUS_COUNTRIES : FOCUS_COUNTRIES.includes(filters.country) ? [filters.country]
    : profile.targetCountries.filter(c => FOCUS_COUNTRIES.includes(c));
  const guides = sources.permitGuides.filter(g => (guideCountries.length ? guideCountries : FOCUS_COUNTRIES).includes(g.code));

  const jobs = result ? [...result.jobs, ...more.jobs] : [];
  const matched = result?.matchedJobs ?? result?.jobs.length ?? 0;
  const countryName = code => sources.countries[code] || code;
  const chosenCountry = filters.country === 'ANY' ? '' : filters.country.split(',').map(countryName).join(', ');
  const realJobs = (sources.companyJobs || 0) + (sources.liveEnabled ? sources.liveJobs : 0);
  const connected = companies.filter(c => c.connected).length;
  return <div className="harbor-jobs">
    <div className="harbor-source-note" role="note">
      <b>Where these jobs come from</b>
      {realJobs > 0
        ? <span>{sources.companyJobs} real postings taken straight from the careers sites of {connected} employers, refreshed every six hours{sources.liveEnabled && sources.liveJobs ? `, plus ${sources.liveJobs} from the public Arbeitnow job board` : ''}. Apply on the employer’s own page. </span>
        : <span>{sources.companyBoardsRefreshing ? 'Harbor is fetching real postings from employers’ careers sites right now. ' : ''}Until they arrive you see {sources.sampleJobs} sample postings written for this demo (no real employer behind them). </span>}
      {(sources.companyBoardsEnabled || sources.liveEnabled) && <button type="button" className="link" onClick={refresh}>Refresh postings</button>}
      {refreshNote && <small>{refreshNote}</small>}
    </div>
    {companies.length > 0 && <CompanyStrip companies={visibleCompanies(companies, result?.jobsByCompany, filters.country)} country={chosenCountry} counts={result?.jobsByCompany} selected={filters.company} onSelect={id => set('company', filters.company === id ? 'ANY' : id)} />}
    {filters.company !== 'ANY' && <p className="harbor-hint">Showing {companies.find(c => c.id === filters.company)?.name || 'one employer'} only. <button type="button" className="link" onClick={() => set('company', 'ANY')}>Show every employer</button></p>}
    {profile.skills.length === 0 && <p className="banner notice">Your profile has no skills yet, so every match score is low. <button className="link" onClick={goToProfile}>Upload your CV</button></p>}

    <form className="panel harbor-filters" onSubmit={e => e.preventDefault()} aria-label="Job filters">
      <label>Keyword<input value={filters.q} onChange={e => set('q', e.target.value)} placeholder="java, kafka, fintech…" /></label>
      <label>Country<select value={filters.country} onChange={e => set('country', e.target.value)}>
        {countryOptions({ names: sources.countries, jobsByCountry: result?.jobsByCountry, targetCountries: profile.targetCountries, selected: filters.country })
          .map(option => <option key={option.value} value={option.value}>{option.label}</option>)}
      </select></label>
      <label>Visa and work permit<select value={filters.visa} onChange={e => set('visa', e.target.value)}>{VISA_FILTERS.map(([v, l]) => <option key={v} value={v}>{l}</option>)}</select></label>
      <label>Remote<select value={filters.remote} onChange={e => set('remote', e.target.value)}>{OPTIONS.harborRemoteFilter.map(option => <option key={option.value} value={option.value}>{option.label}</option>)}</select></label>
      <label>Match<select value={filters.minScore} onChange={e => set('minScore', e.target.value)}>{OPTIONS.harborMatch.map(option => <option key={option.value} value={option.value}>{option.label}</option>)}</select></label>
      <label>Source<select value={filters.source} onChange={e => set('source', e.target.value)}>{OPTIONS.harborSource.map(option => <option key={option.value} value={option.value}>{option.label}</option>)}</select></label>
      <label>Career move<select value={filters.pivot} onChange={e => set('pivot', e.target.value)}>{OPTIONS.harborPivot.map(option => <option key={option.value} value={option.value}>{option.label}</option>)}</select></label>
      <label>Local language<select value={filters.language} onChange={e => set('language', e.target.value)}>{OPTIONS.harborLocalLanguage.map(option => <option key={option.value} value={option.value}>{option.label}</option>)}</select></label>
    </form>
    {result?.categoryLabels && <div className="harbor-categories" role="group" aria-label="Job family">
      <button type="button" aria-pressed={filters.category === 'ANY'} onClick={() => set('category', 'ANY')}>All jobs ({Object.values(result.jobsByCategory || {}).reduce((a, b) => a + b, 0)})</button>
      {Object.entries(result.categoryLabels).filter(([code]) => result.jobsByCategory?.[code]).map(([code, label]) =>
        <button type="button" key={code} aria-pressed={filters.category === code} onClick={() => set('category', code)}>{label} ({result.jobsByCategory[code]})</button>)}
    </div>}
    {profile.citizenship === 'UNKNOWN' && <p className="harbor-hint">Tell Harbor your citizenship group in your <button className="link" onClick={goToProfile}>talent profile</button> to see whether you need a work permit for each job.</p>}
    {error && <Notice tone="error" onDismiss={() => setError('')}>{error}</Notice>}
    {result?.pivot && <PivotPanel pivot={result.pivot} onClear={() => set('pivot', 'ANY')} />}

    <div className="harbor-results-grid">
      <section aria-label="Matched jobs" className="harbor-results">
        {!result && !error && <Loading label="Finding jobs that fit you…" />}
        {result && <p className="harbor-count" role="status">{resultCountText({ shown: jobs.length, matched, total: result.totalJobs })}</p>}
        {jobs.map(item => <JobCard key={item.job.id} item={item} onTrack={track} pivot={filters.pivot} />)}
        {result && jobs.length < matched && <button type="button" className="secondary harbor-more" disabled={more.busy} onClick={showMore}>
          {more.busy ? 'Loading…' : `Show ${Math.min(100, matched - jobs.length)} more`}</button>}
        {result && !matched && <div className="panel harbor-card">
          <h3>No postings match these filters{chosenCountry ? ` in ${chosenCountry}` : ''}.</h3>
          {filters.visa !== 'ANY'
            ? <p>The visa filter may be hiding them: most employers do not say in the posting whether they sponsor a work permit, so ask the recruiter. <button type="button" className="link" onClick={() => set('visa', 'ANY')}>Show postings whatever they say about visas</button></p>
            : <p>Try another keyword, or widen the country.</p>}
        </div>}
      </section>
      <aside className="panel harbor-card harbor-guides" aria-label="Work permit guide">
        <p className="eyebrow">WORK PERMITS</p>
        <h3>{profile.citizenship === 'OTHER' ? 'You need a permit in these countries' : profile.citizenship === 'UNKNOWN' ? 'Do you need a permit?' : 'You can work here without a permit'}</h3>
        {profile.citizenship !== 'OTHER' && profile.citizenship !== 'UNKNOWN' && <p>EU/EEA and Swiss citizens can work in the Nordics and Switzerland without a work permit. Some countries still ask you to register your stay.</p>}
        {guides.map(g => <div className="harbor-guide" key={g.code}><b>{g.name}</b><p>{g.nonEuRoute}</p><a href={g.officialUrl} target="_blank" rel="noreferrer">{g.officialSite} ↗</a></div>)}
        <small>A short summary to start from, not legal advice. Rules change, and the official site decides.</small>
      </aside>
    </div>
  </div>;
}

function Badge({ kind, children }) { return <span className={`harbor-badge ${kind}`}>{children}</span>; }

/** The employers Harbor follows, side by side: tap one to see only its jobs. */
function CompanyStrip({ companies, country, counts, selected, onSelect }) {
  const sorted = [...companies].sort((a, b) => Number(b.connected) - Number(a.connected) || (counts?.[b.id] || 0) - (counts?.[a.id] || 0));
  return <section className="harbor-companies" aria-label="Employers">
    <div className="harbor-companies-head">
      <h3>{country ? `Employers with jobs in ${country}` : 'Employers in Harbor'}</h3>
      <small>{companies.filter(c => c.connected).length} with live postings · {companies.filter(c => !c.connected).length} with a careers link only</small>
    </div>
    <div className="harbor-company-strip">
      {sorted.map(company => company.connected
        ? <button type="button" key={company.id} className="harbor-company" aria-pressed={selected === company.id} onClick={() => onSelect(company.id)}>
            <CompanyLogo companyId={company.id} name={company.name} small />
            <b>{company.name}</b>
            <small>{counts ? `${counts[company.id] || 0} open roles` : `${company.jobs} roles`} · {company.homeName}</small>
          </button>
        : <div key={company.id} className="harbor-company">
            <CompanyLogo companyId={company.id} name={company.name} small />
            <b>{company.name}</b>
            <small>No public job feed yet</small>
            <a href={company.careersUrl} target="_blank" rel="noreferrer">Careers page ↗</a>
          </div>)}
    </div>
  </section>;
}

/** The hiring steps, only as the posting itself describes them. */
function HiringSteps({ process, company }) {
  if (!process) return <div className="harbor-process unknown">
    <p><b>Hiring process:</b> {company} does not describe its interview steps in this posting. Ask the recruiter in your first call how many rounds there are.</p>
  </div>;
  const others = process.steps.length - process.interviews;
  return <div className="harbor-process">
    <div className="harbor-process-head">
      <b>Hiring process</b>
      <Badge kind="accent">{process.steps.length} steps</Badge>
      <Badge kind="good">{process.interviews} {process.interviews === 1 ? 'interview or call' : 'interviews or calls'}</Badge>
      {others > 0 && <Badge kind="muted">{others} {others === 1 ? 'task or other step' : 'tasks or other steps'}</Badge>}
      <small>as written in the posting</small>
    </div>
    <ol>{process.steps.map((step, index) => <li key={index} className={step.interview ? 'interview' : ''}><span>{step.name}{step.detail && <small>{step.detail}</small>}</span></li>)}</ol>
  </div>;
}

function postedLabel(postedAt) {
  if (!postedAt) return '';
  const days = Math.floor((Date.now() - new Date(postedAt).getTime()) / 86400000);
  return days <= 0 ? 'Posted today' : days === 1 ? 'Posted yesterday' : days < 60 ? `Posted ${days} days ago` : `Posted ${new Date(postedAt).toLocaleDateString()}`;
}

/** What the person's developer skills show for the career move they chose. */
function PivotPanel({ pivot, onClear }) {
  return <section className="panel harbor-card harbor-pivot" aria-label="Your experience, translated">
    <div className="harbor-pivot-head">
      <h3><Icon name="move" /> Your experience for {pivot.label}</h3>
      <button type="button" className="link" onClick={onClear}>Stay on my path</button>
    </div>
    {pivot.translated.length
      ? <ul>{pivot.translated.map(b => <li key={b.skill}><b>{b.skill}</b> → {b.shows}</li>)}</ul>
      : <p>Add skills to your profile to see what they show for this move.</p>}
    <small>Only {pivot.label} roles are shown. Rules, no AI.</small>
  </section>;
}

/** "Why this score": the rule parts with their evidence, the posting's own criteria, and an optional, labelled AI reading. */
function MatchDetails({ job, match, pivot }) {
  const [details, setDetails] = useState(null);
  const [busy, setBusy] = useState(false);
  const [raw, setRaw] = useState(false);
  const [error, setError] = useState('');
  async function load(ai) {
    setBusy(true);
    try { setDetails(await harbor(explanationPath(job.id, { pivot, ai }))); setError(''); } catch (e) { setError(e.message); }
    setBusy(false);
  }
  const ai = details?.ai;
  return <details className="harbor-why" onToggle={e => { if (e.currentTarget.open && !details && !busy) load(false); }}>
    <summary>Why {match.score}%?</summary>
    <ol className="harbor-parts">{scoreParts(match.parts).map(part => <li key={part.rule}>
      <span className="harbor-part-head"><b>{part.label}</b><span>{part.points} / {part.max}</span></span>
      <span className="harbor-part-bar" style={{ '--share': part.share }} aria-hidden="true" />
      {part.evidence.map(line => <small key={line}>{line}</small>)}
    </li>)}</ol>
    <p className="harbor-rule-tag"><Badge kind="muted">Rules</Badge> The score above comes only from these rules. No AI.</p>
    {match.missingSkills.length > 0 && <p><b>Missing:</b> {match.missingSkills.join(', ')}</p>}
    {busy && !details && <Loading label="Reading the posting…" />}
    {error && <Notice tone="error" onDismiss={() => setError('')}>{error}</Notice>}
    {details && <>
      {ai?.used
        ? <div className="harbor-ai" role="note" aria-label="AI explanation">
            <Badge kind="accent">{aiLabel(ai)}</Badge>
            <p>{ai.summary}</p>
            {ai.workStyleWhy && <p><small>{ai.workStyleWhy}</small></p>}
            {ai.talkingPoints.length > 0 && <ul>{ai.talkingPoints.map(point => <li key={point}>{point}</li>)}</ul>}
          </div>
        : <div className="harbor-ai-ask">
            {ai?.note && <small>{ai.note}</small>}
            {ai?.available !== false && <button type="button" className="secondary" disabled={busy} onClick={() => load(true)}>
              {busy ? 'Asking…' : `Explain with AI (${ai?.sharesWith || 'AI'})`}</button>}
            {ai?.available !== false && <small>Sends the posting’s requirements and your skill names. No name, no CV text.</small>}
          </div>}
      <button type="button" className="link" aria-expanded={raw} onClick={() => setRaw(!raw)}>{raw ? 'Hide' : 'Show'} the posting’s own criteria (no AI)</button>
      {raw && (details.requirements.length
        ? <ul className="harbor-raw">{details.requirements.map(line => <li key={line}>{line}</li>)}</ul>
        : <p><small>The posting lists no clear requirement lines. Read the full posting below.</small></p>)}
    </>}
  </details>;
}

function JobCard({ item, onTrack, pivot }) {
  const { job, match, applicationStatus } = item;
  const style = workStyleBadge(job.workStyle);
  const [visaKind, visaLabel] = VISA_BADGE[job.visaSignal] || VISA_BADGE.UNKNOWN;
  const [permitKind, permitLabel] = PERMIT_BADGE[match.workPermit] || PERMIT_BADGE.CHECK;
  const sample = job.source === 'SAMPLE';
  const [sourceKind, sourceLabel] = SOURCE_BADGE[job.source] || SOURCE_BADGE.ARBEITNOW;
  return <article className="panel harbor-job">
    <div className="harbor-job-head">
      <CompanyLogo companyId={job.companyId} name={job.company} />
      <div className="harbor-job-title">
        <h3>{job.title}</h3>
        <p>{job.company} · {job.location || job.countryName || 'Location not given'}{job.countryName && job.location && !job.location.includes(job.countryName) ? `, ${job.countryName}` : ''}{job.remote ? ' · Remote' : ''}</p>
        {job.postedAt && <small className="harbor-posted">{postedLabel(job.postedAt)}</small>}
        <div className="harbor-badges">
          <Badge kind={sourceKind}>{sourceLabel}</Badge>
          <Badge kind={visaKind}>{visaLabel}</Badge>
          <Badge kind={permitKind}>{permitLabel}</Badge>
          {LANGUAGE_BADGE[job.languageNeed] && <Badge kind={LANGUAGE_BADGE[job.languageNeed][0]}>{LANGUAGE_BADGE[job.languageNeed][1](job.localLanguage)}</Badge>}
          {style && <span title={workStyleEvidence(job.workStyle)}><Badge kind={style[0]}>{style[1]}</Badge></span>}
          {applicationStatus && <Badge kind="accent">{STATUS_LABELS[applicationStatus]}</Badge>}
        </div>
      </div>
      <div className="harbor-score" style={{ '--score': match.score }} aria-label={`Match ${match.score} percent`}><b>{match.score}%</b><small>match</small></div>
    </div>
    {!sample && <HiringSteps process={job.hiringProcess} company={job.company} />}
    <ul className="harbor-reasons">{match.reasons.map(reason => <li key={reason}>{reason}</li>)}</ul>
    {match.parts && <MatchDetails job={job} match={match} pivot={pivot} />}
    {job.languageNeed !== 'ENGLISH_OK' && ['Danish', 'German'].includes(job.localLanguage) && <p className="harbor-hint">{job.localLanguage} {job.languageNeed === 'REQUIRED' ? 'is required here' : 'helps here'}: practise it in Echo, a few minutes a day.</p>}
    <details><summary>Read the posting</summary><p className="harbor-description">{job.description}</p>{job.tags.length > 0 && <small>Tags: {job.tags.join(', ')}</small>}</details>
    <div className="harbor-actions">
      {job.url && <a className="harbor-apply" href={job.url} target="_blank" rel="noreferrer" onClick={() => { if (!applicationStatus) onTrack(job, 'SAVED'); }}>{job.source === 'COMPANY' ? `Apply on ${job.company}’s site ↗` : 'Apply on the original posting ↗'}</a>}
      {!applicationStatus && <button type="button" className="secondary" onClick={() => onTrack(job, 'SAVED')}>Save</button>}
      {applicationStatus !== 'APPLIED' && <button type="button" className={job.url ? 'secondary' : ''} onClick={() => onTrack(job, 'APPLIED')}>{sample ? 'Mark as applied' : 'I have applied'}</button>}
    </div>
    {sample && <small className="harbor-sample-note">Sample posting: there is no employer to send it to, so “Mark as applied” only records it in your tracker.</small>}
  </article>;
}

function ApplicationsView() {
  const [items, setItems] = useState(null);
  const [notes, setNotes] = useState({});
  const [error, setError] = useState('');
  const load = () => harbor('/applications').then(list => { setItems(list); setError(''); }).catch(e => setError(e.message));
  useEffect(() => { load(); }, []);

  async function update(item, status, note) {
    try { await harbor(`/applications/${encodeURIComponent(item.job.id)}`, { method: 'PUT', body: { status, note } }); await load(); } catch (e) { setError(e.message); }
  }
  async function remove(item) {
    try { await harbor(`/applications/${encodeURIComponent(item.job.id)}`, { method: 'DELETE' }); await load(); } catch (e) { setError(e.message); }
  }
  const counts = Object.keys(STATUS_LABELS).map(s => [s, (items ?? []).filter(i => i.status === s).length]).filter(([, n]) => n);

  if (!items) return error ? <ErrorState title="Your tracker didn’t load" error={error} onRetry={load} /> : <Loading label="Loading your applications…" />;

  return <section className="harbor-applications">
    {error && <Notice tone="error" onDismiss={() => setError('')}>{error}</Notice>}
    <div className="panel harbor-card">
      <p className="eyebrow">YOUR TRACKER</p>
      <h2>{items.length ? `${items.length} role${items.length === 1 ? '' : 's'} you are following` : 'Nothing saved yet'}</h2>
      <p>Harbor’s server never contacts employers. Apply on the posting, or let your own agent send what you approved in Auto-apply. Only you see this list.</p>
      {counts.length > 0 && <div className="harbor-badges">{counts.map(([s, n]) => <Badge key={s} kind="accent">{STATUS_LABELS[s]}: {n}</Badge>)}</div>}
    </div>
    {items.map(item => <article className="panel harbor-job harbor-application" key={item.job.id}>
      <div className="harbor-job-title"><h3>{item.job.title}</h3><p>{item.job.company} · {item.job.location || item.job.countryName}{item.job.source === 'SAMPLE' ? ' · sample posting' : ''}</p>
        <small>Updated {new Intl.DateTimeFormat(undefined, { dateStyle: 'medium' }).format(new Date(item.updatedAt))}</small></div>
      <div className="harbor-inline">
        <label>Status<select value={item.status} onChange={e => update(item, e.target.value, null)}>{Object.entries(STATUS_LABELS).map(([v, l]) => <option key={v} value={v}>{l}</option>)}</select></label>
        <label className="harbor-note">Note<input maxLength={LIMITS.note} value={notes[item.job.id] ?? item.note ?? ''} onChange={e => setNotes(n => ({ ...n, [item.job.id]: e.target.value }))} onBlur={() => { if (notes[item.job.id] !== undefined && notes[item.job.id] !== (item.note ?? '')) update(item, item.status, notes[item.job.id]); }} placeholder="Recruiter name, next step…" /></label>
      </div>
      <div className="harbor-actions">{item.job.url && <a href={item.job.url} target="_blank" rel="noreferrer">Open posting ↗</a>}<button type="button" className="link" onClick={() => remove(item)}>Stop tracking</button></div>
    </article>)}
  </section>;
}

const AUTO_STATUS = {
  DRAFT: ['accent', 'Waiting for you'], APPROVED: ['good', 'Approved · agent will send'], SENT: ['good', 'Sent'],
  NEEDS_YOU: ['warn', 'Agent needs you'], SKIPPED: ['muted', 'Skipped'],
};

/**
 * Auto-apply: Harbor drafts a cover letter for each of your best matches; you edit and approve each one. Only
 * approved letters reach your sending agent (Claude with a browser on your own computer), and any edit after
 * approving takes it back until you approve again.
 */
function AutoApplyView({ goToProfile }) {
  const [data, setData] = useState(null);
  const [letters, setLetters] = useState({});
  const [rules, setRules] = useState(null);
  const [countryText, setCountryText] = useState('');
  const [busy, setBusy] = useState('');
  const [message, setMessage] = useState('');
  const [error, setError] = useState('');
  const load = () => harbor('/auto-apply').then(next => { setData(next); setError(''); }).catch(e => setError(e.message));
  useEffect(() => {
    load();
    harbor('/auto-apply/rules').then(r => { setRules(r); setCountryText(r.countries.join(', ')); }).catch(() => {});
  }, []);

  async function act(key, action, done) {
    setBusy(key); setError(''); setMessage('');
    try { await action(); await load(); if (done) setMessage(done); } catch (e) { setError(e.message); } finally { setBusy(''); }
  }
  const textOf = draft => letters[draft.id] ?? draft.coverLetter;
  const changed = draft => letters[draft.id] !== undefined && letters[draft.id] !== draft.coverLetter;
  const forget = id => setLetters(current => { const next = { ...current }; delete next[id]; return next; });

  const setRule = (key, value) => setRules(current => ({ ...current, [key]: value }));
  const [running, setRunning] = useState(false);
  useEffect(() => {
    if (!running) return undefined;
    // The assistant works in the background: show new drafts as they come, until the run ends.
    const timer = setInterval(async () => {
      try {
        const run = await harbor('/auto-apply/run');
        await load();
        if (!run.running) {
          setRunning(false);
          if (run.problem) setError(run.problem);
          else setMessage(run.drafted ? `${run.drafted} new application${run.drafted === 1 ? '' : 's'}${rules?.autoApprove ? ' approved for your agent' : ' to read'}.` : 'No new roles fit your rules.');
        }
      } catch (e) { setRunning(false); setError(e.message); }
    }, 3000);
    return () => clearInterval(timer);
  }, [running]);
  function findRoles() {
    act('run', async () => {
      const countries = countryText.split(/[\s,]+/).filter(Boolean);
      setRules(await harbor('/auto-apply/rules', { method: 'PUT', body: { ...rules, countries } }));
      await harbor('/auto-apply/run', { method: 'POST' });
      setRunning(true);
    });
  }
  function approveAll(drafts) {
    act('all', async () => {
      const result = await harbor('/auto-apply/approve', { method: 'POST', body: drafts.map(d => ({ id: d.id, coverLetter: d.coverLetter })) });
      setMessage(result.leftOut.length ? `${result.approved.length} approved. ${result.leftOut.length} changed, read again.` : `${result.approved.length} approved. Your agent may send them.`);
    });
  }
  function save(draft) { act(draft.id, async () => { await harbor(`/auto-apply/${draft.id}`, { method: 'PUT', body: { coverLetter: textOf(draft) } }); forget(draft.id); }, 'Saved. Read it once more, then approve.'); }
  function approve(draft) { act(draft.id, () => harbor(`/auto-apply/${draft.id}/approve`, { method: 'POST', body: { coverLetter: draft.coverLetter } }), 'Approved. Your agent may send it now.'); }
  function skip(draft) { act(draft.id, async () => { await harbor(`/auto-apply/${draft.id}/skip`, { method: 'POST' }); forget(draft.id); }); }

  if (!data) return error ? <ErrorState title="Hiring assistant didn’t load" error={error} onRetry={load} /> : <Loading label="Loading your drafts…" />;
  const open = data.drafts.filter(d => d.status !== 'SKIPPED');
  const ready = open.filter(d => (d.status === 'DRAFT' || d.status === 'NEEDS_YOU') && !changed(d));
  const waiting = open.filter(d => d.status === 'DRAFT' || d.status === 'NEEDS_YOU').length;

  return <section className="harbor-applications">
    {error && <Notice tone="error" onDismiss={() => setError('')}>{error}</Notice>}
    {message && <Notice tone="good" onDismiss={() => setMessage('')}>{message}</Notice>}
    <div className="panel harbor-card">
      <p className="eyebrow">AI HIRING ASSISTANT · YOU APPROVE</p>
      <h2>{waiting ? `${waiting} to read` : 'Find your next roles'}</h2>
      <p>Finds roles that fit your rules and writes each letter{data.writtenBy === 'template' ? ' from a template' : ` with ${data.writtenBy}`}. Nothing is sent before you approve.</p>
      {rules && <div className="harbor-inline">
        <label>Match<select value={String(rules.minScore)} onChange={e => setRule('minScore', Number(e.target.value))}>{OPTIONS.harborMatch.filter(o => o.value).map(o => <option key={o.value} value={o.value}>{o.label}</option>)}</select></label>
        <label>Countries<input value={countryText} maxLength={40} placeholder="DK, SE" onChange={e => setCountryText(e.target.value)} /></label>
        <label>Words<input value={rules.keywords} maxLength={LIMITS.harborAssistantWords} placeholder="java backend" onChange={e => setRule('keywords', e.target.value)} /></label>
        <label>Per run<select value={String(rules.perRun)} onChange={e => setRule('perRun', Number(e.target.value))}>{[5, 10, 25, 50].map(n => <option key={n} value={n}>{n === 50 ? 'All (50)' : n}</option>)}</select></label>
        <label className="harbor-check"><input type="checkbox" checked={!!rules.autoApprove} onChange={e => setRule('autoApprove', e.target.checked)} />Auto-approve roles that fit</label>
      </div>}
      {rules?.autoApprove && <Notice>Letters for roles that fit these rules go to your agent without your tap. You can still skip them before it sends.</Notice>}
      <div className="harbor-actions">
        <button type="button" onClick={findRoles} disabled={!!busy || running || !rules}>{busy === 'run' || running ? 'Finding…' : 'Find roles'}</button>
        {ready.length > 1 && <button type="button" onClick={() => approveAll(ready)} disabled={!!busy}>{busy === 'all' ? 'Approving…' : `Approve all ${ready.length}`}</button>}
        <button type="button" className="link" onClick={goToProfile}>Profile</button>
      </div>
    </div>
    {open.map(draft => {
      const [kind, label] = AUTO_STATUS[draft.status] || ['muted', draft.status];
      const editable = ['DRAFT', 'APPROVED', 'NEEDS_YOU'].includes(draft.status);
      return <article className="panel harbor-job harbor-application" key={draft.id}>
        <div className="harbor-job-title"><h3>{draft.job.title}</h3><p>{draft.job.company} · {draft.job.location || draft.job.countryName} · {draft.score}% match</p></div>
        <div className="harbor-badges"><Badge kind={kind}>{label}</Badge>{draft.writtenBy !== 'template' && <Badge kind="muted">AI draft</Badge>}</div>
        {draft.agentNote && <Notice tone={draft.status === 'SENT' ? 'good' : 'info'}>{draft.agentNote}</Notice>}
        <label className="harbor-letter">Cover letter
          <textarea rows={10} maxLength={LIMITS.harborCoverLetter} value={textOf(draft)} readOnly={!editable}
            onChange={e => setLetters(current => ({ ...current, [draft.id]: e.target.value }))} /></label>
        <div className="harbor-actions">
          {editable && changed(draft) && <button type="button" onClick={() => save(draft)} disabled={!!busy}>Save</button>}
          {(draft.status === 'DRAFT' || draft.status === 'NEEDS_YOU') && !changed(draft) && <button type="button" onClick={() => approve(draft)} disabled={!!busy}>Approve</button>}
          {draft.job.url && <a href={draft.job.url} target="_blank" rel="noreferrer">Open posting ↗</a>}
          {draft.status !== 'SENT' && <button type="button" className="link" onClick={() => skip(draft)} disabled={!!busy}>Skip</button>}
        </div>
      </article>;
    })}
  </section>;
}

const CHECK_ICON = { PASS: '✓', WARN: '!', FAIL: '✕' };
const CHECK_WORD = { PASS: 'Good', WARN: 'Improve', FAIL: 'Fix' };

function cvVerdict(score) {
  if (score >= 85) return 'Ready to send';
  if (score >= 60) return 'A few fixes first';
  return 'Needs work before you apply';
}

function CvCheckCard({ check }) {
  const todo = [...check.items.filter(i => i.status === 'FAIL'), ...check.items.filter(i => i.status === 'WARN')];
  const done = check.items.filter(i => i.status === 'PASS');
  const verdict = cvVerdict(check.score);
  const row = item => <li key={item.id} className={`cv-check-item ${item.status.toLowerCase()}`}>
    <span className="cv-check-icon" aria-label={CHECK_WORD[item.status]}>{CHECK_ICON[item.status]}</span>
    <div><b>{item.title}</b><p>{item.detail}</p></div>
  </li>;
  return <section className="cv-check" aria-label="CV check">
    <div className="cv-check-head">
      <div className="harbor-score" style={{ '--score': check.score }} aria-label={`CV check ${check.score} of 100`}><b>{check.score}</b><small>of 100</small></div>
      <div><p className="eyebrow">CV CHECK · STYLE AND FORMAT</p><h3>{verdict}</h3>
        <small>{done.length} of {check.items.length} checks pass.{todo.length > 0 ? ' Fix the points below in your CV file, then upload it again.' : ''}</small></div>
    </div>
    {todo.length > 0 && <ul className="cv-check-list">{todo.map(row)}</ul>}
    {done.length > 0 && <details><summary>{done.length} checks pass</summary><ul className="cv-check-list">{done.map(row)}</ul></details>}
    <small className="cv-check-note">Common recruiter and applicant-tracking guidelines, checked with fixed rules. A guide, not a prediction of interviews.</small>
  </section>;
}
