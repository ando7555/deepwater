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

/** Words a shop search understands for a piece: "navy chinos"; the colour is added when the name lacks it. */
export function shopQuery(piece, categories) {
  const name = (piece?.name || labelOf(categories, piece?.category) || '').trim();
  const colour = (piece?.colour || '').trim();
  const words = colour && !name.toLowerCase().includes(colour.toLowerCase()) ? `${colour} ${name}` : name;
  return words.replace(/\s+/g, ' ').trim();
}

/** Shop search links for one piece, from the SHOP_LINKS data. Empty when there is nothing to search for. */
export function shopLinks(piece, shops, categories) {
  const q = shopQuery(piece, categories);
  if (!q) return [];
  return shops.map(shop => ({ id: shop.id, label: shop.label, href: shop.url.replace('{q}', encodeURIComponent(q)) }));
}

/** Which zone a piece is worn on; a dress sits on the body zone (and covers the legs). */
export function zoneOf(piece, zones) {
  if (!piece?.category) return null;
  return zones.find(zone => zone.kinds[0] === piece.category || (piece.category === 'DRESS' && zone.id === 'body'))?.id ?? null;
}

/** zone id -> the piece worn there. Pieces without a known category are left out (they stay in the list). */
export function dress(look, zones) {
  const worn = {};
  for (const piece of look?.pieces || []) {
    const zone = zoneOf(piece, zones);
    if (zone && !worn[zone]) worn[zone] = piece;
  }
  if (worn.body?.category === 'DRESS' && !worn.legs) worn.legs = worn.body;
  return worn;
}

/**
 * The look with the piece in one zone replaced (or removed when `piece` is null). Choosing a dress removes the
 * top and bottom; choosing a top or bottom removes a dress. The look key changes, so feedback saves the new look.
 */
export function wearIn(look, zoneId, piece, zones) {
  const covers = piece?.category === 'DRESS' ? ['body', 'legs'] : [zoneId];
  const keep = look.pieces.filter(existing => {
    const zone = zoneOf(existing, zones);
    if (existing.category === 'DRESS' && (zoneId === 'body' || zoneId === 'legs')) return false;
    return !covers.includes(zone);
  });
  const pieces = piece ? [...keep, piece] : keep;
  const key = pieces.map(p => p.itemId || `${p.colour || ''} ${p.name}`.trim()).sort().join('|');
  return { ...look, key, pieces };
}

/** Fashion colour names the browser does not know, or knows in a harsher tone. */
export const SWATCHES = { brown: '#7b4a2a', camel: '#c19a6b', cream: '#f3ead3', denim: '#3b5f8a', burgundy: '#7a1f2b', mustard: '#d4a72c', charcoal: '#36454f', blush: '#e8b4b0', rust: '#b7472a', sand: '#d8c3a0', nude: '#e3bc9a' };

/** A best-effort colour for the little dot next to a piece: a known fashion colour, a CSS colour name, else neutral. */
export function swatch(colour) {
  const name = (colour || '').trim().toLowerCase().replace(/\s+/g, '');
  if (SWATCHES[name]) return SWATCHES[name];
  if (globalThis.CSS?.supports?.('color', name)) return name;
  return 'var(--line)';
}
