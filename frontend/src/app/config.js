/*
 * What the app offers, as data. Screens read these lists instead of spelling names, hints and
 * languages inline, so adding a product, theme or language is a change here, not in five places.
 */

/**
 * Categories group the products by what they help with. Home shows one row per category, in this order.
 * 'build' is the owner's own tools. `icon` names an icon in ui/icons.jsx.
 */
export const CATEGORIES = [
  { id: 'learn', name: 'Learn', icon: 'learn' },
  { id: 'work', name: 'Work & move', icon: 'work' },
  { id: 'connect', name: 'People', icon: 'people' },
  { id: 'style', name: 'Style', icon: 'style' },
  { id: 'build', name: 'Build', icon: 'build', ownerOnly: true },
];

/**
 * The products. `tag` is the one short line shown on Home and under the page title; `line` is the longer
 * description, used only on the sign-in page and as a tooltip.
 */
export const PRODUCTS = [
  { id: 'echo', name: 'Echo', icon: 'echo', hint: 'Languages', category: 'learn', tag: 'Languages, by pattern',
    line: 'Short lessons that explain the pattern, reviews just before you would forget, and Danish PD3, German B1 and Polish B1 exam practice with an examiner that says if you look ready.' },
  { id: 'harbor', name: 'Harbor', icon: 'harbor', hint: 'Jobs', category: 'work', tag: 'Find the job. Plan the move.',
    line: 'Upload your CV, see matched jobs in Denmark and the Nordics with visa and language filters, then follow a step-by-step plan for the move.' },
  { id: 'amber', name: 'Amber', icon: 'amber', hint: 'Connections', category: 'connect', tag: 'Meet people. Both say yes first.',
    line: 'Dating and new friends. Every suggestion says why it appears, and chat opens only when you both say yes.' },
  { id: 'savour', name: 'Savour', icon: 'savour', hint: 'Style', category: 'style', tag: 'Looks from the clothes you own',
    line: 'Tell Savour where you are going, the weather and your mood; it builds looks from the clothes you own, says why, and learns from what you love.' },
];

/**
 * "Your story": one story a person tells, shared with each product only if they switch it on. It belongs to the
 * account, not to a product. `uses` says in a few words what that product does with it.
 */
export const STORY = { id: 'story', name: 'Your story', icon: 'story', tag: 'Tell it once. You choose who uses it.', nav: false };
export const STORY_SHARING = [
  { id: 'amber', uses: 'Traits in “why you match” + a short story card' },
  { id: 'harbor', uses: 'Job title, skills and a career story to confirm' },
  { id: 'savour', uses: 'One look for the occasion in your story' },
];

/** Shown on the welcome page only; it cannot be opened yet. */
export const COMING_SOON = [];

export const PRODUCT_IDS = PRODUCTS.map(product => product.id);

/** The owner-only tools, shown under the 'build' category. */
export const OWNER_TOOLS = [
  { id: 'workspace', name: 'AI workspace', short: 'Workspace', icon: 'workspace', hint: 'Build', category: 'build', tag: 'Your AI team. Your decisions.', ownerOnly: true,
    line: 'Talk with your five AI roles by voice, approve tasks and accept the evidence.' },
];

/**
 * Every signed-in screen, in nav order: one registry that the header nav, Home and each page header read.
 * `nav: false` keeps a screen out of the nav (Ask AI has its own header button). To add a screen: add it
 * here, add its icon in ui/icons.jsx, and render it in main.jsx.
 */
export const SCREENS = [
  { id: 'home', name: 'Home', icon: 'home', tag: 'Everything in one place' },
  STORY,
  ...PRODUCTS,
  { id: 'news', name: 'Knowledge', icon: 'knowledge', tag: 'Latest AI news for software engineering' },
  { id: 'ask', name: 'Ask AI', icon: 'ask', tag: 'Your data, explained. Every step shown.', nav: false },
  ...OWNER_TOOLS,
];
export const SCREEN_IDS = SCREENS.map(screen => screen.id);

export function screenOf(id) {
  return SCREENS.find(screen => screen.id === id) ?? SCREENS[0];
}

/** The nav items a person sees: owner-only screens only for the owner. */
export function navScreens({ owner = false } = {}) {
  return SCREENS.filter(screen => screen.nav !== false && (owner || !screen.ownerOnly));
}

/** Products and tools grouped by category, in CATEGORIES order; empty categories are left out. */
export function byCategory({ owner = false, soon = COMING_SOON } = {}) {
  const items = [...PRODUCTS, ...soon.map(item => ({ ...item, soon: true })), ...(owner ? OWNER_TOOLS : [])];
  return CATEGORIES.filter(category => owner || !category.ownerOnly)
    .map(category => ({ ...category, items: items.filter(item => item.category === category.id) }))
    .filter(category => category.items.length);
}

export function productName(id) {
  if (id === 'home') return '';
  return SCREENS.find(screen => screen.id === id)?.name ?? '';
}

/**
 * Echo's languages. Every language works the same way: cards, story lessons and (when published) lessons.
 * `exam` is exam practice with an examiner (Danish, German and Polish so far). `example` is the placeholder shown when a learner adds a card.
 */
export const ECHO_LANGUAGES = [
  { code: 'da', name: 'Danish', course: true, example: 'en kat', exam: { id: 'danish-pd3', label: 'PD3 exam practice' } },
  { code: 'de', name: 'German', course: true, example: 'die Katze', exam: { id: 'german-b1', label: 'B1 exam practice' } },
  { code: 'pl', name: 'Polish', course: true, example: 'ten kot', exam: { id: 'polish-b1', label: 'B1 exam practice' } },
  { code: 'es', name: 'Spanish', course: true, example: 'el gato' },
];
export const EXAM_IDS = ECHO_LANGUAGES.filter(language => language.exam).map(language => language.exam.id);

/** The Echo language an exam belongs to: 'danish-pd3' -> the Danish entry. */
export function languageOfExam(examId) {
  return ECHO_LANGUAGES.find(language => language.exam?.id === examId);
}
export const COURSE_LANGUAGES = ECHO_LANGUAGES.filter(language => language.course);

export function languageName(code) {
  return ECHO_LANGUAGES.find(language => language.code === code)?.name ?? code ?? '';
}

export function languageExample(code) {
  return ECHO_LANGUAGES.find(language => language.code === code)?.example ?? '';
}

/** "Sofia Berg" -> "SB"; empty names give "?". */
export function initials(name) {
  const letters = (name || '').split(/\s+/).filter(Boolean).slice(0, 2).map(part => part[0].toUpperCase()).join('');
  return letters || '?';
}
