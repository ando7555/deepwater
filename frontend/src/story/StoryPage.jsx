import React, { useEffect, useState } from 'react';
import { productName } from '../app/config.js';
import { Button, EmptyState, ErrorState, Loading, Notice, Panel, Pill } from '../ui/index.jsx';
import StoryComposer, { ConsentSwitches, stories } from './StoryComposer.jsx';
import { sharedWith, signalChips } from './storyTools.js';

/** "Your story": tell a story once, see what Deepwater read in it, and switch each product on or off. */
export default function StoryPage({ onOpen }) {
  const [list, setList] = useState(null);
  const [reader, setReader] = useState(null);
  const [loadError, setLoadError] = useState(null);
  const [error, setError] = useState('');

  const load = () => {
    setLoadError(null);
    Promise.all([stories(''), stories('/reader')]).then(([mine, status]) => { setList(mine); setReader(status); }).catch(setLoadError);
  };
  useEffect(load, []);

  if (!list) return loadError ? <ErrorState title="Your stories didn’t load" error={loadError} onRetry={load} /> : <Loading label="Loading your stories…" />;

  const replace = story => setList(current => current.map(item => item.id === story.id ? story : item));

  async function consent(story, consents) {
    setError('');
    try { replace(await stories(`/${story.id}/consent`, { method: 'PUT', body: consents })); } catch (e) { setError(e.message); }
  }

  async function remove(story) {
    setError('');
    try { await stories(`/${story.id}`, { method: 'DELETE' }); setList(current => current.filter(item => item.id !== story.id)); } catch (e) { setError(e.message); }
  }

  return <div className="story-page">
    <StoryComposer reader={reader} onSaved={story => setList(current => [story, ...current])} />
    {error && <Notice tone="error" onDismiss={() => setError('')}>{error}</Notice>}
    {list.length === 0 && <EmptyState title="No story yet">Write a few lines above. Nothing is shared until you switch a product on.</EmptyState>}
    {list.map(story => <Panel as="article" key={story.id} className="story-item">
      <p className="story-text">{story.text}</p>
      <div className="story-chips" aria-label="What Deepwater read">
        {signalChips(story.signals).map(chip => <Pill key={chip.kind + chip.label} tone="soft" className={`story-chip ${chip.kind}`}>{chip.label}</Pill>)}
        <small className="story-read-by">{story.readBy === 'AI' ? 'Read by AI' : 'Read by rules'}</small>
      </div>
      <ConsentSwitches consents={story.consents} onChange={next => consent(story, next)} />
      <div className="story-actions">
        <Button variant="quiet" onClick={() => onOpen('echo', 'story')}>Learn it in Echo</Button>
        {sharedWith(story.consents).map(id => <Button key={id} variant="quiet" onClick={() => onOpen(id)}>Open {productName(id)}</Button>)}
        <Button variant="danger" aria-label="Delete story" onClick={() => remove(story)}>Delete</Button>
      </div>
    </Panel>)}
  </div>;
}

/** A short story card for other screens (Amber profiles): traits, life event and the first lines. */
export function StoryCardView({ story, title = 'Story' }) {
  if (!story) return null;
  return <div className="story-card">
    <b>{title}</b>
    {story.excerpt && <p>{story.excerpt}</p>}
    <div className="story-chips">
      {(story.traits || []).map(trait => <Pill key={trait} tone="soft">{trait}</Pill>)}
      {story.lifeEvent && <Pill tone="muted">{story.lifeEvent}</Pill>}
    </div>
  </div>;
}
