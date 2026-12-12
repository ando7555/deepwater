/*
 * Savour's small pure helpers, kept out of the screen so they can be tested without a browser.
 */

/** Groups wardrobe pieces by category in the server's category order; empty categories are left out. */
export function groupByCategory(items, categories) {
  return categories
    .map(category => ({ ...category, items: items.filter(item => item.category === category.id) }))
    .filter(group => group.items.length > 0);
}

/** The label for an option id, or the id itself when the list does not know it. */
export function labelOf(options, id) {
  return options?.find(option => option.id === id)?.label ?? id ?? '';
}

/** "red, Olive , red" -> ['red', 'olive']: the colours a person typed, cleaned up. */
export function parseColours(text) {
  return [...new Set((text || '').split(',').map(colour => colour.trim().toLowerCase()).filter(Boolean))];
}

/** How many pieces of a look the person owns, and the plain pieces still to add. */
export function lookSummary(look) {
  const owned = look.pieces.filter(piece => piece.itemId).length;
  const toAdd = look.pieces.filter(piece => !piece.itemId).map(piece => piece.name);
  return { owned, toAdd };
}

/** Whether a wardrobe has enough for real looks: something to wear on top and bottom (or a dress), and shoes. */
export function wardrobeGaps(items) {
  const has = id => items.some(item => item.category === id);
  const gaps = [];
  if (!has('DRESS') && !has('TOP')) gaps.push('a top');
  if (!has('DRESS') && !has('BOTTOM')) gaps.push('trousers or a skirt');
  if (!has('SHOES')) gaps.push('shoes');
  return gaps;
}

/** The sentence under the looks: where they came from. */
export function sourceText(source, sharesWith) {
  return source === 'AI'
    ? `Suggested by the AI stylist${sharesWith ? ` (${sharesWith})` : ''} from your own wardrobe.`
    : 'Built by Savour’s own rules from your wardrobe, taste and earlier choices.';
}
