// The course as levels: A1 → A2 → B1 → exam. Shared by the learner's path and the owner's Course screen.

/** What each level is for, per language. A level not listed here still shows, under its band name. */
export const COURSE_LEVELS = {
  da: [
    { band: 'A1', title: 'Foundations', goal: 'Greet, introduce yourself, order, ask the way and make plans.' },
    { band: 'A2', title: 'Everyday Denmark', goal: 'Talk about what you did, see a doctor, rent a flat, take the bus and say what you can and must do.' },
    { band: 'B1', title: 'Work and society', goal: 'Handle the workplace and a job interview, give your opinion with reasons and write a clear email.' },
    { band: 'PD3', title: 'Exam readiness', goal: 'Know each part of Prøve i Dansk 3 and how to tackle it, then take the practice tests.' },
    { band: 'B2', title: 'Beyond the exam', goal: 'Say what you would do, report what others said, use sin and hans right and link your arguments.' },
    { band: 'C1', title: 'Fine tuning', goal: 'Sound natural with jo, da, vel and nu, use idioms and build long compound words.' },
  ],
  pl: [
    { band: 'A1', title: 'Pierwsze kroki', goal: 'Introduce yourself, know the three genders, give prices and say what you have and do not have.' },
    { band: 'A2', title: 'Codzienność', goal: 'Tell what happened, choose the right aspect, see a doctor, say where things are and make plans.' },
    { band: 'B1', title: 'Egzamin B1', goal: 'The grammar, writing forms and speaking tasks of the state B1 exam, then the practice tests and handwritten writing checked by your teacher.' },
    { band: 'B2', title: 'Styl i urzędy', goal: 'Use the passive, the conditional and adverbial participles, and write formally to offices and employers.' },
    { band: 'C1', title: 'Precyzja', goal: 'Idioms, advanced argument and verbs of motion with prefixes.' },
  ],
  de: [
    { band: 'A0', title: 'Erste Wörter', goal: 'Say who you are with sein and learn every noun with der, die or das.' },
    { band: 'A1', title: 'Ankommen', goal: 'Order in a café, put the verb second, say no with nicht and kein, and use separable verbs.' },
    { band: 'A2', title: 'Alltag', goal: 'Tell what you did, use the dative, say what you can and must do, and join sentences with weil and dass.' },
    { band: 'B1', title: 'Arbeit und Prüfung', goal: 'Tell a story in the past, describe people at work, make polite requests, write emails and know the Goethe-Zertifikat B1.' },
  ],
  es: [
    { band: 'A1', title: 'Primeros pasos', goal: 'Introduce yourself, use el and la, choose ser or estar, and say what you like.' },
    { band: 'A2', title: 'La vida diaria', goal: 'Tell what happened, what you have done and what you used to do, and make plans.' },
    { band: 'B1', title: 'Trabajo y examen', goal: 'Use the subjunctive, give opinions, write a formal email and know the DELE B1.' },
  ],
};

/** "A2 · everyday life" → "A2". Matches EchoCourseService.bandOf on the server. */
export function bandOf(level) {
  const band = (level || '').split('·')[0].trim().toUpperCase();
  return band || 'OTHER';
}

/** The level's title for a language, or the band itself. */
export function levelInfo(languageCode, band) {
  const known = (COURSE_LEVELS[languageCode] || []).find(level => level.band === band);
  return known || { band, title: band === 'OTHER' ? 'Other lessons' : band, goal: '' };
}

/**
 * Owner view: lessons grouped by level in course order (known levels first, then any others),
 * each with counts. Archived versions are left out.
 */
export function groupByLevel(lessons, languageCode) {
  const order = (COURSE_LEVELS[languageCode] || []).map(level => level.band);
  const groups = new Map(order.map(band => [band, []]));
  lessons.filter(lesson => lesson.languageCode === languageCode && lesson.reviewStatus !== 'ARCHIVED' && !lesson.audio)
    .forEach(lesson => {
      const band = bandOf(lesson.level);
      if (!groups.has(band)) groups.set(band, []);
      groups.get(band).push(lesson);
    });
  return [...groups.entries()].map(([band, items]) => ({
    ...levelInfo(languageCode, band),
    band,
    lessons: items,
    waiting: items.filter(lesson => lesson.reviewStatus === 'DRAFT' || lesson.reviewStatus === 'UNPUBLISHED').length,
    live: items.filter(lesson => lesson.reviewStatus === 'PUBLISHED').length,
  }));
}

/** Plain-word status for the owner. */
export function statusLabel(status) {
  return { DRAFT: 'Not published yet', PUBLISHED: 'Learners see it', UNPUBLISHED: 'Taken down' }[status] || status;
}

/** Reads a dropped/chosen file as text; rejects anything that is clearly not a lesson file. */
export function fileProblem(file) {
  if (!file) return 'Choose a file.';
  if (!/\.json$/i.test(file.name)) return 'A lesson file ends in .json.';
  if (file.size > 400_000) return 'The file is too big. Split it into smaller files.';
  return '';
}
