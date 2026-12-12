/*
 * What the app offers, as data. Screens read these lists instead of spelling names, hints and
 * languages inline, so adding a product, theme or language is a change here, not in five places.
 */

/**
 * Categories group the products by what they help with. Home shows one section per category, in this
 * order; the header shows the category word under each product name. 'build' is the owner's own tools.
 */
export const CATEGORIES = [
  { id: 'learn', name: 'Learn', line: 'Languages, courses and exam practice.' },
  { id: 'work', name: 'Work & move', line: 'Jobs, your CV and the move abroad.' },
  { id: 'connect', name: 'People', line: 'Dating and new friends, by choice.' },
  { id: 'style', name: 'Style', line: 'How you look and how you feel in it.' },
  { id: 'build', name: 'Build', line: 'Your AI team, tasks and the news they work from.', ownerOnly: true },
];

export const PRODUCTS = [
  { id: 'echo', name: 'Echo', hint: 'Languages', category: 'learn', tag: 'Danish, German or Polish',
    line: 'Short lessons that explain the pattern, reviews just before you would forget, and Danish PD3, German B1 and Polish B1 exam practice with an examiner that says if you look ready.' },
  { id: 'harbor', name: 'Harbor', hint: 'Jobs', category: 'work', tag: 'Find a job and move to Denmark',
    line: 'Upload your CV, see matched jobs in Denmark and the Nordics with visa and language filters, then follow a step-by-step plan for the move.' },
  { id: 'amber', name: 'Amber', hint: 'Connections', category: 'connect', tag: 'Meet people, by choice',
    line: 'Dating and new friends. Every suggestion says why it appears, and chat opens only when you both say yes.' },
  { id: 'savour', name: 'Savour', hint: 'Style', category: 'style', tag: 'Your AI stylist',
    line: 'Tell Savour where you are going, the weather and your mood; it builds looks from the clothes you own, says why, and learns from what you love.' },
];

/** Shown on the welcome page only; it cannot be opened yet. */
export const COMING_SOON = [];

export const PRODUCT_IDS = PRODUCTS.map(product => product.id);

/** Every signed-in screen the header can open: Home, each product, Ask AI (the agent) and the owner's AI workspace. */
export const SCREEN_IDS = ['home', ...PRODUCT_IDS, 'ask', 'news', 'workspace'];

/** The owner-only tools, shown under the 'build' category. */
export const OWNER_TOOLS = [
  { id: 'workspace', name: 'AI workspace', hint: 'Build', category: 'build', tag: 'Only you see this',
    line: 'Talk with your five AI roles by voice, approve tasks and accept the evidence.' },
];

/** Products and tools grouped by category, in CATEGORIES order; empty categories are left out. */
export function byCategory({ owner = false, soon = COMING_SOON } = {}) {
  const items = [...PRODUCTS, ...soon.map(item => ({ ...item, soon: true })), ...(owner ? OWNER_TOOLS : [])];
  return CATEGORIES.filter(category => owner || !category.ownerOnly)
    .map(category => ({ ...category, items: items.filter(item => item.category === category.id) }))
    .filter(category => category.items.length);
}

export function productName(id) {
  if (id === 'home') return '';
  return [...PRODUCTS, ...OWNER_TOOLS].find(product => product.id === id)?.name ?? '';
}

/**
 * Echo's languages. `course` languages have lessons and cards; `exam` is exam practice with an examiner
 * (Danish, German and Polish have both). `example` is the placeholder shown when a learner adds a card.
 */
export const ECHO_LANGUAGES = [
  { code: 'da', name: 'Danish', course: true, example: 'en kat', exam: { id: 'danish-pd3', label: 'PD3 exam practice' } },
  { code: 'de', name: 'German', course: true, example: 'die Katze', exam: { id: 'german-b1', label: 'B1 exam practice' } },
  { code: 'pl', name: 'Polish', course: true, example: 'ten kot', exam: { id: 'polish-b1', label: 'B1 exam practice' } },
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
