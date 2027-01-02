/**
 * How much of the main navigation fits in the room the header gives it, measured, not guessed from the window width.
 * `items` are the nav buttons as they measure with their labels: `full` (whole button) and `label` (the label and
 * the gap before it). `chrome` is the nav's own padding, borders and gaps between buttons.
 *
 * - 'full': every button shows icon and label.
 * - 'active': only the open screen keeps its label; the others show their icon (the name is in the tooltip).
 * - 'icons': icons only.
 */
export function navFit({ available, items, activeIndex = -1, chrome = 0 }) {
  if (!items.length || !(available > 0)) return 'full';
  const full = chrome + items.reduce((sum, item) => sum + item.full, 0);
  if (full <= available) return 'full';
  const icons = chrome + items.reduce((sum, item) => sum + item.full - item.label, 0);
  const active = activeIndex >= 0 ? icons + items[activeIndex].label : icons;
  return active <= available ? 'active' : 'icons';
}

/** "Andranik Khachatryan" -> "Andranik": the account chip shows a first name, never a wrapped full name. */
export function firstName(name) {
  const first = String(name ?? '').trim().split(/\s+/)[0];
  return first || '';
}
