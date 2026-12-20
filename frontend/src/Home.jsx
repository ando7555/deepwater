import React from 'react';
import { STORY, STORY_SHARING, byCategory, productName, screenOf } from './app/config.js';
import { Icon, PageHeader } from './ui/index.jsx';
import AiNewsFeed from './news/AiNewsFeed.jsx';

function firstName(name) {
  return (name || '').trim().split(/\s+/)[0] || 'there';
}

/**
 * Every product as an icon tile, grouped by category (CATEGORIES and PRODUCTS in app/config.js). The same grid
 * is on the sign-in page and on Home, so the app looks the same before and after you sign in.
 */
export function ProductGrid({ owner = false, status = {}, onOpen, headingLevel = 2 }) {
  const Heading = `h${headingLevel}`;
  return <div className="home-categories">
    {byCategory({ owner }).map(category => <section key={category.id} className={`home-category home-category-${category.id}`} aria-labelledby={`cat-${category.id}`}>
      <Heading id={`cat-${category.id}`}><Icon name={category.icon} size={16} />{category.name}</Heading>
      <div className="home-tiles">
        {category.items.map(item => item.soon
          ? <div key={item.id} className="home-tile soon" title={item.line}><Icon name={item.icon} size={28} /><b>{item.name}</b><span>{item.tag}</span></div>
          : <button key={item.id} type="button" className="home-tile" title={item.line} onClick={() => onOpen(item.id)}>
            <span className="home-tile-icon"><Icon name={item.icon} size={28} /></span>
            <b>{item.name}</b><span>{item.tag}</span>
            {status[item.id] && <span className="pill home-tile-status">{status[item.id]}</span>}
          </button>)}
      </div>
    </section>)}
  </div>;
}

/**
 * The page you land on after signing in. Two parts: every product as an icon tile, grouped by category
 * (from CATEGORIES and PRODUCTS in app/config.js), and the Knowledge feed, the latest AI news that further
 * work builds on. `status` adds a small count to a tile, e.g. { echo: '3 to review' }.
 */
export default function Home({ user, owner, status = {}, onOpen }) {
  const knowledge = screenOf('news');
  return <div className="home">
    <PageHeader icon="home" title={`Hi ${firstName(user.name)}`} line={screenOf('home').tag} />

    <button type="button" className="home-story" onClick={() => onOpen(STORY.id)}>
      <span className="home-tile-icon"><Icon name={STORY.icon} size={28} /></span>
      <span><b>{STORY.name}</b><span>{STORY.tag}</span>
        <small>Feeds {['echo', ...STORY_SHARING.map(item => item.id)].map(productName).join(' · ')}</small></span>
      <Icon name="arrow" size={18} />
    </button>

    <ProductGrid owner={owner} status={status} onOpen={onOpen} />

    <section className="home-news" aria-labelledby="home-news-title">
      <header><h2 id="home-news-title"><Icon name={knowledge.icon} size={20} />{knowledge.name}</h2>
        <button type="button" className="ui-button-quiet" onClick={() => onOpen('news')}>All <Icon name="arrow" size={16} /></button></header>
      <AiNewsFeed compact limit={6} />
    </section>
  </div>;
}
