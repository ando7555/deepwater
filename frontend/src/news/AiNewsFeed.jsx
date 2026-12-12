import React, { useEffect, useState } from 'react';
import { restClient } from '../app/http.js';
import { EmptyState, ErrorState, Loading, Pill, Segmented } from '../ui/index.jsx';
import { TOPICS, newsAge, newsQuery, productName, safeLink, topicLabel } from './newsTools.js';

// Latest AI news for software engineering: Deepwater's knowledge base, read from public feeds every few hours.
// compact: a short list for the Home page (no topic filter). Without compact: the full page with topic filters.

const api = restClient('/api/v1/news');

export default function AiNewsFeed({ compact = false, limit }) {
  const [topic, setTopic] = useState('');
  const [state, setState] = useState({ loading: true, error: '', items: [] });
  const size = limit || (compact ? 5 : 40);

  function load() {
    setState(current => ({ ...current, loading: true, error: '' }));
    return api(newsQuery({ topic: compact ? '' : topic, limit: size }))
      .then(feed => setState({ loading: false, error: '', items: feed?.items || [] }))
      .catch(e => setState({ loading: false, error: e.message, items: [] }));
  }
  useEffect(() => { load(); }, [topic, size, compact]);

  return <section className={`ai-news${compact ? ' compact' : ''}`} aria-label="Latest AI news for software engineering">
    {!compact && <Segmented label="News topic" options={TOPICS} value={topic} onChange={setTopic} />}
    {state.loading && state.items.length === 0 && <Loading label="Loading the latest AI news…" lines={compact ? 2 : 4} />}
    {state.error && <ErrorState title="The news didn’t load" error={state.error} onRetry={load} />}
    {!state.loading && !state.error && state.items.length === 0 &&
      <EmptyState title="No news yet">The feeds are read every few hours. Check back soon.</EmptyState>}
    {state.items.length > 0 && <ol className="ai-news-list">
      {state.items.map(item => <NewsCard key={item.id} item={item} compact={compact} />)}
    </ol>}
  </section>;
}

export function NewsCard({ item, compact, children }) {
  const link = safeLink(item.url);
  return <li className="ai-news-card">
    <div className="ai-news-meta">
      <Pill tone="soft">{topicLabel(item.topic)}</Pill>
      <span>{item.source}</span>
      <time dateTime={item.publishedAt}>{newsAge(item.publishedAt)}</time>
    </div>
    {link ? <a className="ai-news-title" href={link} target="_blank" rel="noopener noreferrer">{item.title}</a>
      : <b className="ai-news-title">{item.title}</b>}
    {!compact && item.summary && <p>{item.summary}</p>}
    {!compact && item.products?.length > 0 && <div className="ai-news-products">
      {item.products.map(p => <Pill key={p} tone="muted">{productName(p)}</Pill>)}</div>}
    {children}
  </li>;
}
