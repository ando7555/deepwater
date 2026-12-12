import React from 'react';
import { byCategory } from './app/config.js';

// Optional sections other work adds as their own files; Home shows them once they exist.
const NEWS = Object.values(import.meta.glob('./news/AiNewsFeed.jsx', { eager: true }))[0]?.default;

function firstName(name) {
  return (name || '').trim().split(/\s+/)[0] || 'there';
}

/**
 * The page you land on after signing in: every product, grouped by category, with one line of status
 * where we have it, and the latest AI news for software engineering below.
 */
export default function Home({ user, owner, status = {}, onOpen }) {
  const categories = byCategory({ owner });
  return <div className="home">
    <section className="home-hero">
      <p className="eyebrow">Deepwater · Home</p>
      <h1>Hi {firstName(user.name)}. Where to today?</h1>
      <p className="intro">Everything in one account, grouped by what it helps you with.</p>
    </section>

    <div className="home-categories">
      {categories.map(category => <section key={category.id} className={`home-category home-category-${category.id}`} aria-labelledby={`cat-${category.id}`}>
        <header><h2 id={`cat-${category.id}`}>{category.name}</h2><p>{category.line}</p></header>
        <div className="home-tiles">
          {category.items.map(item => item.soon
            ? <div key={item.id} className="home-tile soon"><div className="home-tile-top"><b>{item.name}</b><span className="pill muted">{item.tag}</span></div><p>{item.line}</p></div>
            : <button key={item.id} type="button" className="home-tile" onClick={() => onOpen(item.id)}>
              <div className="home-tile-top"><b>{item.name}</b>{status[item.id] && <span className="pill">{status[item.id]}</span>}</div>
              <p>{item.line}</p>
              <span className="home-tile-go" aria-hidden="true">Open →</span>
            </button>)}
        </div>
      </section>)}
    </div>

    {NEWS && <section className="home-news" aria-labelledby="home-news-title">
      <header><h2 id="home-news-title">Latest in AI for software engineering</h2></header>
      <NEWS compact limit={6} />
    </section>}
  </div>;
}
