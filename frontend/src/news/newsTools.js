// Rules for the AI news feed, kept out of the JSX so node:test can check them.

/** Topics of the AI news for software engineering, in the order the server sorts them. */
export const TOPICS = [
  { id: '', label: 'All' },
  { id: 'CODING', label: 'Coding' },
  { id: 'AGENTS', label: 'Agents & MCP' },
  { id: 'MODELS', label: 'Models' },
  { id: 'INFRA', label: 'Infra' },
  { id: 'SECURITY', label: 'Security' },
  { id: 'GENERAL', label: 'General' },
];

export const NEWS_PRODUCTS = [
  { id: 'ECHO', label: 'Echo' },
  { id: 'HARBOR', label: 'Harbor' },
  { id: 'AMBER', label: 'Amber' },
  { id: 'AI_FASHION', label: 'AI Fashion' },
  { id: 'ASK_DEEPWATER', label: 'Ask Deepwater' },
  { id: 'PLATFORM', label: 'Platform' },
];

export function topicLabel(id) {
  return TOPICS.find(topic => topic.id === id)?.label ?? 'General';
}

export function productName(id) {
  return NEWS_PRODUCTS.find(product => product.id === id)?.label ?? id;
}

/** "30 min ago", "5 h ago", "yesterday", "4 days ago". */
export function newsAge(publishedAt, now = Date.now()) {
  const at = new Date(publishedAt).getTime();
  if (!Number.isFinite(at)) return '';
  const minutes = Math.max(0, Math.round((now - at) / 60000));
  if (minutes < 60) return `${minutes} min ago`;
  const hours = Math.round(minutes / 60);
  if (hours < 24) return `${hours} h ago`;
  const days = Math.round(hours / 24);
  return days === 1 ? 'yesterday' : `${days} days ago`;
}

/** Only http(s) links are opened; anything else from a feed is shown without a link. */
export function safeLink(url) {
  return /^https?:\/\//i.test(url || '') ? url : null;
}

/** The query string for /api/v1/news. */
export function newsQuery({ topic, product, limit } = {}) {
  const params = new URLSearchParams();
  if (topic) params.set('topic', topic);
  if (product) params.set('product', product);
  if (limit) params.set('limit', String(limit));
  const text = params.toString();
  return text ? `?${text}` : '';
}
