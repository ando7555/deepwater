create table if not exists accounts (
  id varchar(36) primary key, name varchar(160) not null, email varchar(320) unique not null, password_hash varchar(100) not null,
  created_at timestamp with time zone not null default current_timestamp
);
create table if not exists user_sessions (
  token varchar(64) primary key, account_id varchar(36) not null references accounts(id),
  expires_at timestamp with time zone not null
);
create table if not exists audit_events (
  id varchar(36) primary key, event_type varchar(120) not null,
  aggregate_id varchar(36) not null, occurred_at timestamp with time zone not null default current_timestamp
);

-- Echo learner preferences, teacher-reviewed language lessons, and practice records.
create table if not exists echo_learner_profiles (
  account_id varchar(36) primary key references accounts(id),
  language_code varchar(8) not null default 'da',
  goal varchar(300) not null,
  self_reported_level varchar(32) not null,
  diagnostic_score integer not null,
  starting_route varchar(24) not null,
  created_at timestamp with time zone not null default current_timestamp,
  updated_at timestamp with time zone not null default current_timestamp
);
create table if not exists echo_lessons (
  id varchar(120) primary key,
  language_code varchar(8) not null default 'da',
  review_status varchar(24) not null default 'DRAFT',
  version integer not null default 1,
  revision_of varchar(120) references echo_lessons(id),
  created_by varchar(36) references accounts(id),
  approved_by varchar(36) references accounts(id),
  approved_at timestamp with time zone,
  title varchar(240) not null,
  level varchar(32) not null,
  topic varchar(120) not null,
  objective varchar(500) not null,
  explanation varchar(3000) not null,
  source_reference varchar(500) not null,
  content_status varchar(120) not null,
  skill_key varchar(120) not null,
  sort_order integer not null
);
alter table echo_learner_profiles add column if not exists language_code varchar(8) not null default 'da';
alter table echo_lessons add column if not exists language_code varchar(8) not null default 'da';
alter table echo_lessons add column if not exists review_status varchar(24) not null default 'DRAFT';
alter table echo_lessons add column if not exists version integer not null default 1;
alter table echo_lessons add column if not exists revision_of varchar(120) references echo_lessons(id);
alter table echo_lessons add column if not exists created_by varchar(36) references accounts(id);
alter table echo_lessons add column if not exists approved_by varchar(36) references accounts(id);
alter table echo_lessons add column if not exists approved_at timestamp with time zone;
create index if not exists echo_lessons_language_review on echo_lessons(language_code,review_status,sort_order);
-- Story-based course: every lesson opens with an episode of one running story per language.
alter table echo_lessons add column if not exists story_title varchar(160);
alter table echo_lessons add column if not exists story_text varchar(2000);
alter table echo_lessons add column if not exists story_translation varchar(2000);
create table if not exists echo_exercises (
  id varchar(120) primary key,
  lesson_id varchar(120) not null references echo_lessons(id),
  position integer not null,
  task_type varchar(24) not null,
  prompt varchar(1000) not null,
  expected_answer varchar(500),
  feedback_correct varchar(1000) not null,
  feedback_incorrect varchar(1000) not null,
  unique(lesson_id, position)
);
create table if not exists echo_exercise_answers (
  exercise_id varchar(120) not null references echo_exercises(id),
  answer_text varchar(500) not null,
  sort_order integer not null,
  primary key(exercise_id, sort_order)
);
create table if not exists echo_exercise_options (
  exercise_id varchar(120) not null references echo_exercises(id),
  option_key varchar(16) not null,
  option_text varchar(500) not null,
  sort_order integer not null,
  primary key(exercise_id, option_key)
);

-- Rights-aware music and podcast lessons remain private until teacher approval.
create table if not exists echo_audio_lessons (
  lesson_id varchar(120) primary key references echo_lessons(id),
  media_type varchar(16) not null,
  source_title varchar(240) not null,
  creator varchar(240) not null,
  source_url varchar(1500) not null,
  playback_url varchar(1500),
  editorial_band varchar(16) not null,
  topic_tags varchar(500) not null,
  speech_rate integer not null,
  vocabulary_density integer not null,
  idiom_density integer not null,
  pronunciation_load integer not null,
  topic_familiarity integer not null,
  before_listening_prompt varchar(1000) not null,
  gist_prompt varchar(1000) not null,
  focus_prompt varchar(1000) not null,
  transcript_text varchar(5000),
  rights_basis varchar(24) not null,
  link_allowed boolean not null default false,
  playback_allowed boolean not null default false,
  transcript_allowed boolean not null default false,
  rights_reference varchar(500) not null,
  rights_expires_at date
);
create table if not exists echo_audio_attempts (
  id varchar(36) primary key,
  account_id varchar(36) not null references accounts(id),
  lesson_id varchar(120) not null references echo_audio_lessons(lesson_id),
  task_type varchar(24) not null,
  response_chars integer not null,
  transcript_used boolean not null,
  confidence integer not null,
  created_at timestamp with time zone not null default current_timestamp
);
create index if not exists echo_audio_attempts_account_created on echo_audio_attempts(account_id, created_at);

create table if not exists echo_attempts (
  id varchar(36) primary key,
  account_id varchar(36) not null references accounts(id),
  exercise_id varchar(120) not null references echo_exercises(id),
  answer varchar(2000) not null,
  is_correct boolean,
  is_transfer boolean not null default false,
  created_at timestamp with time zone not null default current_timestamp
);
create index if not exists echo_attempts_account_created on echo_attempts(account_id, created_at);
create table if not exists echo_skill_states (
  account_id varchar(36) not null references accounts(id),
  skill_key varchar(120) not null,
  mastery decimal(5,4) not null default 0,
  correct_streak integer not null default 0,
  interval_days integer not null default 1,
  next_review_at timestamp with time zone,
  attempts integer not null default 0,
  updated_at timestamp with time zone not null default current_timestamp,
  primary key(account_id, skill_key)
);

-- Google OAuth support
alter table accounts add column if not exists google_sub varchar(255);
create unique index if not exists accounts_google_sub on accounts(google_sub);
alter table accounts alter column password_hash drop not null;
create table if not exists oauth_login_codes (
  code varchar(64) primary key, account_id varchar(36) not null references accounts(id),
  expires_at timestamp with time zone not null
);

-- Email verification: Google-verified accounts count as verified.
alter table accounts add column if not exists email_verified boolean not null default false;
update accounts set email_verified=true where google_sub is not null and not email_verified;
create table if not exists email_verification_tokens (
  token_hash varchar(64) primary key, account_id varchar(36) not null references accounts(id),
  expires_at timestamp with time zone not null,
  created_at timestamp with time zone not null default current_timestamp
);

-- Phrase cards learners write for themselves, reviewed on a calm Leitner schedule (box 0–5).
create table if not exists echo_cards (
  id varchar(36) primary key,
  account_id varchar(36) not null references accounts(id),
  language_code varchar(8) not null,
  front varchar(300) not null,
  back varchar(300) not null,
  lesson_id varchar(120) references echo_lessons(id),
  review_box integer not null default 0,
  next_review_at timestamp with time zone not null,
  reviewed_at timestamp with time zone,
  created_at timestamp with time zone not null default current_timestamp
);
create index if not exists echo_cards_account_language on echo_cards(account_id, language_code, next_review_at);
alter table echo_cards add column if not exists miss_count integer not null default 0;
alter table echo_cards add column if not exists last_miss varchar(300);

-- Optional personal details owned by the Deepwater account (shared by Echo and future products).
create table if not exists person_profiles (
  account_id varchar(36) primary key references accounts(id),
  phone varchar(16),
  city varchar(120),
  country varchar(80),
  native_language varchar(60),
  about varchar(500),
  updated_at timestamp with time zone not null default current_timestamp
);

-- Harbor: a talent profile built from the person's CV, job postings from public sources (or clearly
-- marked samples), and the person's own application tracker. Deleted with the account.
create table if not exists harbor_profiles (
  account_id varchar(36) primary key references accounts(id),
  headline varchar(200),
  summary varchar(2000),
  skills varchar(2000) not null default '',
  years_experience integer,
  languages varchar(500) not null default '',
  citizenship varchar(16) not null default 'UNKNOWN',
  target_countries varchar(200) not null default '',
  remote_preference varchar(16) not null default 'ANY',
  cv_file_name varchar(255),
  cv_text varchar(60000),
  updated_at timestamp with time zone not null default current_timestamp
);
create table if not exists harbor_jobs (
  id varchar(200) primary key,
  source varchar(32) not null,
  title varchar(300) not null,
  company varchar(200) not null,
  country_code varchar(2),
  location varchar(200),
  remote boolean not null default false,
  visa_signal varchar(16) not null default 'UNKNOWN',
  description varchar(20000) not null,
  tags varchar(1000) not null default '',
  url varchar(1500),
  posted_at timestamp with time zone,
  fetched_at timestamp with time zone not null default current_timestamp
);
create index if not exists harbor_jobs_country on harbor_jobs(country_code);
-- The employer in harbor/companies.json when the posting came from that company's own job board.
alter table harbor_jobs add column if not exists company_id varchar(60);
create index if not exists harbor_jobs_company on harbor_jobs(company_id);
create table if not exists harbor_applications (
  id varchar(36) primary key,
  account_id varchar(36) not null references accounts(id),
  job_id varchar(200) not null references harbor_jobs(id),
  status varchar(16) not null,
  note varchar(1000),
  created_at timestamp with time zone not null default current_timestamp,
  updated_at timestamp with time zone not null default current_timestamp,
  unique(account_id, job_id)
);
-- Styling and formatting check of the last uploaded CV, as JSON (CvCheck).
alter table harbor_profiles add column if not exists cv_check varchar(8000);
-- Harbor move planner: the person's plan for moving to Denmark (track, target date) and where each step stands.
create table if not exists harbor_move_plans (
  account_id varchar(36) primary key references accounts(id),
  country varchar(2) not null default 'DK',
  track varchar(16),
  move_date date,
  updated_at timestamp with time zone not null default current_timestamp
);
create table if not exists harbor_move_steps (
  account_id varchar(36) not null references accounts(id),
  step_id varchar(40) not null,
  status varchar(8) not null,
  note varchar(500),
  updated_at timestamp with time zone not null default current_timestamp,
  primary key(account_id, step_id)
);
-- Polish B1 practice exam attempts. result is the whole marked attempt as JSON (ExamService.Result).
create table if not exists exam_attempts (
  id varchar(36) primary key,
  account_id varchar(36) not null references accounts(id),
  exam_id varchar(40) not null,
  eligible boolean not null,
  level_estimate varchar(8) not null,
  average_percent integer not null,
  result varchar(60000) not null,
  created_at timestamp with time zone not null default current_timestamp
);
create index if not exists exam_attempts_account on exam_attempts(account_id, created_at);
-- Amber: opt-in connections. A person joins by creating an Amber profile; other members only ever see
-- its random member id, never the account id or email. Rows are removed when the person leaves Amber
-- or deletes the account (see AmberService.leave and PlatformService.deleteAccount).
create table if not exists amber_profiles (
  account_id varchar(36) primary key references accounts(id),
  member_id varchar(36) unique not null,
  display_name varchar(40) not null,
  age integer not null,
  area varchar(80) not null,
  intents varchar(100) not null,
  interests varchar(600) not null default '',
  about varchar(300),
  visible boolean not null default true,
  share_learning boolean not null default false,
  created_at timestamp with time zone not null default current_timestamp,
  updated_at timestamp with time zone not null default current_timestamp
);
-- Pass (comes back after 30 days) or hide (never again). The other person is never told.
create table if not exists amber_decisions (
  account_id varchar(36) not null,
  target_account_id varchar(36) not null,
  decision varchar(8) not null,
  decided_at timestamp with time zone not null default current_timestamp,
  primary key(account_id, target_account_id)
);
-- An invitation becomes the connection once accepted. Status: PENDING, ACCEPTED, DECLINED, WITHDRAWN, ENDED.
create table if not exists amber_invitations (
  id varchar(36) primary key,
  sender_id varchar(36) not null,
  recipient_id varchar(36) not null,
  status varchar(12) not null,
  created_at timestamp with time zone not null default current_timestamp,
  responded_at timestamp with time zone,
  ended_at timestamp with time zone
);
create index if not exists amber_invitations_sender on amber_invitations(sender_id, status);
create index if not exists amber_invitations_recipient on amber_invitations(recipient_id, status);
create table if not exists amber_messages (
  id varchar(36) primary key,
  invitation_id varchar(36) not null references amber_invitations(id),
  sender_id varchar(36) not null,
  body varchar(1000) not null,
  created_at timestamp with time zone not null default current_timestamp
);
create index if not exists amber_messages_invitation on amber_messages(invitation_id, created_at);
-- Blocks are keyed on the account, so leaving and rejoining Amber does not undo someone else's block.
create table if not exists amber_blocks (
  blocker_id varchar(36) not null,
  blocked_id varchar(36) not null,
  created_at timestamp with time zone not null default current_timestamp,
  primary key(blocker_id, blocked_id)
);
-- Reports wait here for a human reviewer. The reported person never sees them.
create table if not exists amber_reports (
  id varchar(36) primary key,
  reporter_id varchar(36) not null,
  reported_id varchar(36) not null,
  reason varchar(24) not null,
  note varchar(1000),
  status varchar(12) not null default 'OPEN',
  created_at timestamp with time zone not null default current_timestamp
);
-- One Deepwater profile (2026-11-27): the public part of the person's profile lives on the account and is shared
-- by Echo, Harbor and Amber. public_name is the first name other people see; the account name stays private.
alter table person_profiles add column if not exists public_name varchar(40);
alter table person_profiles add column if not exists birth_date date;
alter table person_profiles add column if not exists bio varchar(500);
-- Languages the person knows. level: NATIVE, FLUENT, GOOD, BASIC.
create table if not exists person_languages (
  account_id varchar(36) not null references accounts(id),
  language varchar(40) not null,
  level varchar(8) not null,
  position integer not null,
  primary key(account_id, language)
);
-- Profile photos: re-encoded as JPEG on upload (which drops EXIF data such as GPS position), at most 4 per person.
create table if not exists person_photos (
  id varchar(36) primary key,
  account_id varchar(36) not null references accounts(id),
  position integer not null,
  content_type varchar(32) not null,
  bytes bytea not null,
  created_at timestamp with time zone not null default current_timestamp
);
create index if not exists person_photos_account on person_photos(account_id, position);
-- Amber reads name, age, area and intro from the Deepwater profile. Each extra field is shown only if switched on.
-- photos_visibility: CONNECTED (only after both say yes, the default) or MEMBERS (everyone who can see the profile).
alter table amber_profiles add column if not exists share_languages boolean not null default true;
alter table amber_profiles add column if not exists share_harbor boolean not null default false;
alter table amber_profiles add column if not exists photos_visibility varchar(12) not null default 'CONNECTED';
-- Ending a conversation kindly: who ended it and the short note they chose (a fixed choice, never free text).
alter table amber_invitations add column if not exists ended_by varchar(36);
alter table amber_invitations add column if not exists closing_note varchar(24);
-- Move Amber's own name, area and intro into the Deepwater profile once, then stop reading them.
alter table amber_profiles alter column display_name drop not null;
alter table amber_profiles alter column area drop not null;
alter table amber_profiles alter column age drop not null;
insert into person_profiles(account_id) select a.account_id from amber_profiles a
  left join person_profiles p on p.account_id=a.account_id where a.display_name is not null and p.account_id is null;
update person_profiles set
  public_name=coalesce(public_name, (select a.display_name from amber_profiles a where a.account_id=person_profiles.account_id)),
  city=coalesce((select a.area from amber_profiles a where a.account_id=person_profiles.account_id), city),
  bio=coalesce(bio, (select a.about from amber_profiles a where a.account_id=person_profiles.account_id))
  where account_id in (select a.account_id from amber_profiles a where a.display_name is not null);
update amber_profiles set display_name=null, area=null, about=null where display_name is not null;
-- Ask Deepwater: the person agreed to send their questions and Deepwater data to the named AI company.
-- No row means no agreement; withdrawing deletes the row.
create table if not exists assistant_consents (
  account_id varchar(36) primary key,
  shared_with varchar(60) not null,
  granted_at timestamp with time zone not null default current_timestamp
);
-- AI workspace (owner only): tasks the owner's AI roles propose and work on, and an append-only activity log.
-- Status: PROPOSED -> APPROVED -> IN_PROGRESS -> IN_REVIEW -> DONE; PROPOSED -> REJECTED; IN_REVIEW -> IN_PROGRESS;
-- with the story autopilot APPROVED -> SPEC -> SPEC_REVIEW -> IN_PROGRESS (see TaskStatus).
-- approved_hash binds the owner's approval to the exact task text; an edit after approval needs a new approval.
create table if not exists workspace_tasks (
  id varchar(36) primary key,
  title varchar(120) not null,
  product varchar(20) not null,
  role_id varchar(40) not null,
  objective varchar(2000) not null,
  acceptance_criteria varchar(8000) not null,
  status varchar(12) not null,
  proposed_by varchar(60) not null,
  approved_hash varchar(64),
  approved_at timestamp with time zone,
  evidence varchar(4000),
  version int not null default 0,
  created_at timestamp with time zone not null default current_timestamp,
  updated_at timestamp with time zone not null default current_timestamp
);
create index if not exists workspace_tasks_status on workspace_tasks(status, updated_at);
-- Story autopilot: an approved task becomes a GitHub issue (SPEC -> SPEC_REVIEW -> IN_PROGRESS), and the draft pull
-- request the GitHub Action opens is linked here. Statuses SPEC and SPEC_REVIEW fit in status varchar(12).
alter table workspace_tasks add column if not exists issue_number integer;
alter table workspace_tasks add column if not exists issue_url varchar(300);
alter table workspace_tasks add column if not exists pr_url varchar(300);
create table if not exists workspace_events (
  id varchar(36) primary key,
  task_id varchar(36) not null references workspace_tasks(id),
  actor varchar(60) not null,
  action varchar(20) not null,
  detail varchar(4000),
  created_at timestamp with time zone not null default current_timestamp
);
create index if not exists workspace_events_task on workspace_events(task_id, created_at);

-- The owner's conversations with each AI role in the voice room, so a talk can be continued later.
create table if not exists workspace_talk (
  id varchar(36) primary key,
  account_id varchar(64) not null,
  role_id varchar(40) not null,
  speaker varchar(10) not null,
  text varchar(8000) not null,
  tools varchar(500),
  created_at timestamp with time zone not null
);
create index if not exists workspace_talk_role on workspace_talk(account_id, role_id, created_at);

-- AI news knowledge base: the latest AI news for software engineering from free public RSS/Atom feeds, sorted by
-- topic and by the Deepwater products it touches. Members read it on Home; the AI workspace recombines it into task
-- proposals. url is the item's identity; used_at marks items already recombined.
create table if not exists ai_news (
  id varchar(36) primary key,
  source varchar(80) not null,
  title varchar(300) not null,
  url varchar(1000) not null unique,
  summary varchar(1000),
  topic varchar(20) not null,
  products varchar(120) not null,
  published_at timestamp with time zone not null,
  fetched_at timestamp with time zone not null,
  used_at timestamp with time zone
);
create index if not exists ai_news_published on ai_news(published_at);

-- Handwritten writing practice: the learner hands in photos of a page written by hand; the AI checks it like a
-- teacher (word count, marked mistakes, missing task points, comment), then the teacher verifies before the learner
-- sees the result. status: WAITING_FOR_TEACHER (AI checked or AI unavailable) or VERIFIED.
create table if not exists writing_submissions (
  id varchar(36) primary key,
  account_id varchar(36) not null references accounts(id),
  task_id varchar(60) not null,
  status varchar(24) not null,
  ai_check varchar(20000),
  ai_note varchar(500),
  final_check varchar(20000),
  verified_by varchar(36),
  verified_at timestamp with time zone,
  created_at timestamp with time zone not null default current_timestamp
);
create index if not exists writing_submissions_account on writing_submissions(account_id, created_at);
create index if not exists writing_submissions_status on writing_submissions(status, created_at);
create table if not exists writing_pages (
  submission_id varchar(36) not null references writing_submissions(id),
  account_id varchar(36) not null references accounts(id),
  position integer not null,
  bytes bytea not null,
  primary key (submission_id, position)
);
-- Amber "New in town": the city a person is moving to (or just moved to) and the month, both optional.
alter table amber_profiles add column if not exists moving_to varchar(80);
alter table amber_profiles add column if not exists moving_month varchar(7);
-- Amber safe meeting: a plan to meet in a public place, proposed in a conversation and accepted by the other person.
-- Status: PROPOSED, ACCEPTED, DECLINED, CANCELLED. Removed with the conversation's people (leave Amber, delete account).
create table if not exists amber_meetings (
  id varchar(36) primary key,
  invitation_id varchar(36) not null references amber_invitations(id),
  proposed_by varchar(36) not null,
  place varchar(120) not null,
  starts_at timestamp with time zone not null,
  status varchar(12) not null,
  created_at timestamp with time zone not null default current_timestamp
);
create index if not exists amber_meetings_invitation on amber_meetings(invitation_id, created_at);
-- A private link a person gives one trusted contact: it shows the plan and whether they checked in safe.
-- The token is the only key; it stops working 48 hours after the meeting starts.
create table if not exists amber_safety_links (
  token varchar(64) primary key,
  meeting_id varchar(36) not null references amber_meetings(id),
  account_id varchar(36) not null,
  check_in_by timestamp with time zone not null,
  checked_in_at timestamp with time zone,
  created_at timestamp with time zone not null default current_timestamp,
  unique(meeting_id, account_id)
);
-- Savour (AI fashion): the person's own wardrobe, taste and looks they loved or rejected. Deleted with the account.
create table if not exists savour_preferences (
  account_id varchar(36) primary key references accounts(id),
  styles varchar(200),
  avoid_colours varchar(400),
  note varchar(300),
  updated_at timestamp with time zone not null default current_timestamp
);
create table if not exists savour_items (
  id varchar(36) primary key,
  account_id varchar(36) not null references accounts(id),
  name varchar(60) not null,
  category varchar(16) not null,
  colour varchar(30),
  style varchar(16),
  warmth varchar(8),
  created_at timestamp with time zone not null default current_timestamp
);
create index if not exists savour_items_account on savour_items(account_id);
create table if not exists savour_looks (
  id varchar(36) primary key,
  account_id varchar(36) not null references accounts(id),
  look_key varchar(400) not null,
  occasion varchar(16),
  verdict varchar(8) not null,
  item_ids varchar(400),
  look varchar(8000) not null,
  created_at timestamp with time zone not null default current_timestamp
);
create index if not exists savour_looks_account on savour_looks(account_id, created_at);
-- "Your story" (2026-12-18): one story a person tells, read into a few signals (traits, profession, life event,
-- occasion, style words, skills). Each product sees the signals only if the person switched it on (all off by
-- default). life_event and profession are copies of the signals for the owner's anonymous Story pulse (groups of 5+).
create table if not exists story (
  id varchar(36) primary key,
  account_id varchar(36) not null references accounts(id),
  text varchar(2000) not null,
  source_language varchar(8) not null,
  created_at timestamp with time zone not null default current_timestamp,
  share_with_amber boolean not null default false,
  share_with_harbor boolean not null default false,
  share_with_savour boolean not null default false,
  signals varchar(2000),
  signals_source varchar(8),
  life_event varchar(24),
  profession varchar(40)
);
create index if not exists story_account on story(account_id, created_at);
-- What each product keeps from a story it may use. Deleted when the person switches that product off,
-- deletes the story, or deletes the account.
create table if not exists amber_story_signals (
  story_id varchar(36) primary key,
  account_id varchar(36) not null references accounts(id),
  traits varchar(200) not null default '',
  life_event varchar(24),
  excerpt varchar(200),
  updated_at timestamp with time zone not null default current_timestamp
);
create index if not exists amber_story_signals_account on amber_story_signals(account_id, updated_at);
create table if not exists harbor_story_suggestions (
  story_id varchar(36) primary key,
  account_id varchar(36) not null references accounts(id),
  profession varchar(40),
  skills varchar(400) not null default '',
  traits varchar(200) not null default '',
  life_event varchar(24),
  dismissed boolean not null default false,
  updated_at timestamp with time zone not null default current_timestamp
);
create index if not exists harbor_story_suggestions_account on harbor_story_suggestions(account_id, updated_at);
create table if not exists savour_story_hints (
  story_id varchar(36) primary key,
  account_id varchar(36) not null references accounts(id),
  occasion varchar(24),
  style_words varchar(200) not null default '',
  updated_at timestamp with time zone not null default current_timestamp
);
create index if not exists savour_story_hints_account on savour_story_hints(account_id, updated_at);
-- Harbor auto-apply: an application Harbor drafted for one matched job. Nothing is sent until the person approves
-- that exact text (approved_hash is the SHA-256 of the cover letter they approved); the sending agent may only
-- read rows whose text still matches it. Status: DRAFT, APPROVED, SENT, NEEDS_YOU, SKIPPED.
create table if not exists harbor_auto_apply (
  id varchar(36) primary key,
  account_id varchar(36) not null references accounts(id),
  job_id varchar(200) not null references harbor_jobs(id),
  status varchar(16) not null,
  score int not null,
  cover_letter varchar(6000) not null,
  written_by varchar(40) not null,
  approved_hash varchar(64),
  approved_at timestamp with time zone,
  sent_at timestamp with time zone,
  agent_note varchar(1000),
  created_at timestamp with time zone not null default current_timestamp,
  updated_at timestamp with time zone not null default current_timestamp,
  unique(account_id, job_id)
);
-- Harbor hiring assistant: the person's standing rules for finding roles to draft applications for.
create table if not exists harbor_hiring_assistant (
  account_id varchar(36) primary key references accounts(id),
  min_score int not null,
  countries varchar(200) not null default '',
  keywords varchar(200) not null default '',
  per_run int not null,
  updated_at timestamp with time zone not null default current_timestamp
);
-- The person's own switch: letters for roles that fit the rules are approved without a tap (off by default).
alter table harbor_hiring_assistant add column if not exists auto_approve boolean not null default false;
-- Echo grammar vector search (ADR-0003 §6): one vector per grammar point, re-made only when its text or model changes.
create table if not exists echo_grammar_vectors (
  point_id varchar(120) primary key,
  language_code varchar(8) not null,
  text_hash varchar(64) not null,
  model varchar(120) not null,
  dimension integer not null,
  vector text not null,
  created_at timestamp with time zone not null default current_timestamp
);
