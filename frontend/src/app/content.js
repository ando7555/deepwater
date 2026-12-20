/*
 * What each screen shows, as data: its tabs, the choices in its drop-downs and the length limits of its
 * fields. Screens read these instead of spelling them inline, so a tab, an option or a limit changes here,
 * once. Products, categories, screens and languages live in config.js; this file is everything inside them.
 * Limits match the backend's validation (see the DTOs); change both together.
 */

/** Section tabs per screen. Each id gets its icon from TAB_ICONS in ui/icons.jsx. */
export const TABS = {
  echo: [
    { id: 'today', label: 'Today' }, { id: 'practice', label: 'Practice' }, { id: 'writing', label: 'Writing' },
    { id: 'story', label: 'Story' }, { id: 'cards', label: 'Cards' }, { id: 'progress', label: 'Progress' },
  ],
  harbor: [
    { id: 'move', label: 'Move' }, { id: 'jobs', label: 'Jobs' }, { id: 'profile', label: 'Profile' }, { id: 'autoapply', label: 'Assistant' },
    { id: 'applications', label: 'Applications' },
  ],
  amber: [
    { id: 'discover', label: 'Discover' }, { id: 'invitations', label: 'Invitations' },
    { id: 'connections', label: 'Conversations' }, { id: 'profile', label: 'My profile' },
  ],
  savour: [
    { id: 'looks', label: 'Get a look' }, { id: 'wardrobe', label: 'Wardrobe' }, { id: 'saved', label: 'Saved' }, { id: 'taste', label: 'Taste' },
  ],
  workspace: [
    { id: 'board', label: 'Board' }, { id: 'news', label: 'Ideas' }, { id: 'pulse', label: 'Story pulse' }, { id: 'voice', label: 'Talk' },
    { id: 'new', label: 'New' }, { id: 'team', label: 'AI team' }, { id: 'connect', label: 'Claude Code' },
  ],
};

/** The tabs of a screen with live badges added: tabsWith('amber', { invitations: 2 }). */
export function tabsWith(screen, badges = {}) {
  return (TABS[screen] || []).map(tab => ({ ...tab, badge: badges[tab.id] || undefined }));
}

/** Drop-down choices. `value` is what the backend receives; `label` is what people read. */
export const OPTIONS = {
  // Echo onboarding: how familiar the language feels. {language} is replaced with the language name.
  echoFamiliarity: [
    { value: 'new', label: 'I’m new to {language}' },
    { value: 'some', label: 'I know a few things' },
    { value: 'comfortable', label: 'I can manage simple conversations' },
  ],
  echoAudioMedium: [{ value: 'ALL', label: 'All lessons' }, { value: 'MUSIC', label: 'Music' }, { value: 'PODCAST', label: 'Podcasts' }],
  echoAudioConfidence: [
    { value: 1, label: '1 · not sure' }, { value: 2, label: '2 · somewhat sure' }, { value: 3, label: '3 · somewhat sure' },
    { value: 4, label: '4 · somewhat sure' }, { value: 5, label: '5 · very sure' },
  ],
  harborRemotePreference: [{ value: 'ANY', label: 'On-site or remote' }, { value: 'REMOTE_ONLY', label: 'Remote only' }, { value: 'ONSITE', label: 'On-site only' }],
  harborRemoteFilter: [{ value: 'ANY', label: 'On-site or remote' }, { value: 'REMOTE', label: 'Remote only' }, { value: 'ONSITE', label: 'On-site only' }],
  harborMatch: [{ value: '', label: 'Any match' }, { value: '40', label: '40% or better' }, { value: '60', label: '60% or better' }, { value: '80', label: '80% or better' }],
  harborSource: [{ value: 'ALL', label: 'All sources' }, { value: 'SAMPLE', label: 'Sample postings' }, { value: 'LIVE', label: 'Live postings' }],
  harborLocalLanguage: [{ value: 'ANY', label: 'Any' }, { value: 'NO_LOCAL_REQUIRED', label: 'Hide jobs that require it' }],
  harborPivot: [
    { value: 'ANY', label: 'Stay on my path' }, { value: 'PRODUCT', label: 'Move to product' },
    { value: 'ARCHITECTURE', label: 'Move to architecture' }, { value: 'ENGINEERING', label: 'Move to hands-on engineering' },
  ],
};

/** "I’m new to {language}" -> "I’m new to Danish". */
export function fillLabel(label, values = {}) {
  return label.replace(/\{(\w+)\}/g, (match, key) => values[key] ?? match);
}

/** Field length limits, shared by every form that has the field. */
export const LIMITS = {
  personName: 160, publicName: 40, phone: 24, city: 120, country: 80, languageName: 60,
  passwordMin: 12, passwordMax: 72,
  longText: 500, note: 1000, cardSide: 300, echoGoal: 300, exerciseShort: 200,
  storyMin: 20, storyText: 2000,
  harborHeadline: 200, harborCoverLetter: 6000, harborAssistantWords: 200, harborSkill: 60, harborSummary: 2000, harborCvText: 60000,
};

/**
 * Savour: where "Shop" links go. {q} becomes the piece, e.g. "navy chinos". Add, remove or reorder shops here;
 * the first one is the main button. Search pages only: no affiliate ids, no tracking.
 */
export const SHOP_LINKS = [
  { id: 'google', label: 'Google Shopping', url: 'https://www.google.com/search?tbm=shop&q={q}' },
  { id: 'zalando', label: 'Zalando', url: 'https://www.zalando.dk/catalog/?q={q}' },
  { id: 'hm', label: 'H&M', url: 'https://www2.hm.com/en_gb/search-results.html?q={q}' },
];

/**
 * Savour's 3D persona: body zones, top to bottom. `kinds` are the clothing categories a zone can wear (the first
 * is the default when you change a zone). A dress fills the body and legs zones at once.
 */
export const PERSONA_ZONES = [
  { id: 'head', label: 'Accessory', kinds: ['ACCESSORY'] },
  { id: 'outer', label: 'Jacket', kinds: ['OUTERWEAR'] },
  { id: 'body', label: 'Top', kinds: ['TOP', 'DRESS'] },
  { id: 'legs', label: 'Bottom', kinds: ['BOTTOM', 'DRESS'] },
  { id: 'feet', label: 'Shoes', kinds: ['SHOES'] },
];

/** Colours offered when you recolour a piece on the persona. */
export const PERSONA_COLOURS = ['black', 'white', 'navy', 'grey', 'beige', 'camel', 'brown', 'olive', 'denim', 'burgundy', 'red', 'blush'];
