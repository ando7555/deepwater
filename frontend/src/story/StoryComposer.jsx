import React, { useState } from 'react';
import { ECHO_LANGUAGES, STORY_SHARING, productName } from '../app/config.js';
import { LIMITS } from '../app/content.js';
import { restClient } from '../app/http.js';
import { Button, Choice, Field, Icon, Notice } from '../ui/index.jsx';
import { toggleConsent } from './storyTools.js';

export const stories = restClient('/api/v1/stories');

/** Which language a story is written in: English plus every Echo language. */
const SOURCE_LANGUAGES = [{ code: 'en', name: 'English' }, ...ECHO_LANGUAGES.map(({ code, name }) => ({ code, name }))];

/** One switch per product: off by default, and what that product does with the story. */
export function ConsentSwitches({ consents, onChange, disabled }) {
  return <fieldset className="story-consents">
    <legend>Share with</legend>
    {STORY_SHARING.map(item => <label key={item.id} className={`story-consent${consents[item.id] ? ' on' : ''}`}>
      <input type="checkbox" role="switch" checked={Boolean(consents[item.id])} disabled={disabled}
        aria-label={`Share with ${productName(item.id)}`} onChange={() => onChange(toggleConsent(consents, item.id))} />
      <Icon name={item.id} size={18} />
      <span><b>{productName(item.id)}</b><small>{item.uses}</small></span>
      <span className="story-consent-state">{consents[item.id] ? 'On' : 'Off'}</span>
    </label>)}
  </fieldset>;
}

/**
 * The one shared story composer: the text, its language, an optional AI read and the per-product switches
 * (all off until the person turns one on). `reader` is { aiAvailable, sharesWith } from /api/v1/stories/reader.
 */
export default function StoryComposer({ reader, onSaved }) {
  const [text, setText] = useState('');
  const [language, setLanguage] = useState('en');
  const [useAi, setUseAi] = useState(false);
  const [consents, setConsents] = useState({ amber: false, harbor: false, savour: false });
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const length = text.trim().length;

  async function save(event) {
    event.preventDefault();
    setBusy(true); setError('');
    try {
      const story = await stories('', { method: 'POST', body: { text, sourceLanguage: language, useAi, consents } });
      setText(''); onSaved(story);
    } catch (e) { setError(e.message); } finally { setBusy(false); }
  }

  return <form className="panel story-composer" onSubmit={save}>
    <Field as="textarea" label="Your story" rows={5} maxLength={LIMITS.storyText} value={text} onChange={e => setText(e.target.value)}
      placeholder="Where you come from, what changed, what is next…" hint={`${length} / ${LIMITS.storyText}`} />
    <div className="story-composer-row">
      <Field as="select" label="Written in" value={language} onChange={e => setLanguage(e.target.value)}>
        {SOURCE_LANGUAGES.map(option => <option key={option.code} value={option.code}>{option.name}</option>)}
      </Field>
      {reader?.aiAvailable && <Choice checked={useAi} onChange={e => setUseAi(e.target.checked)}>
        Read with AI <small>(sends the text to {reader.sharesWith})</small>
      </Choice>}
    </div>
    <ConsentSwitches consents={consents} onChange={setConsents} disabled={busy} />
    {error && <Notice tone="error">{error}</Notice>}
    <Button type="submit" disabled={busy || length < LIMITS.storyMin}>{busy ? 'Saving…' : 'Save story'}</Button>
  </form>;
}
