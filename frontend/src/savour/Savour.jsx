import React, { useEffect, useState } from 'react';
import { restClient } from '../app/http.js';
import { Button, Choice, EmptyState, ErrorState, Field, FormGrid, Loading, Notice, Panel, Pill, SectionHeading, Segmented, Tabs, useForm } from '../ui/index.jsx';
import { groupByCategory, labelOf, lookSummary, parseColours, sourceText, wardrobeGaps } from './savourTools.js';
import './savour.css';

// Savour: Deepwater's AI fashion product. A stylist that builds looks from the clothes you own, says why,
// and learns from what you love. Tagline: "Savour life."

const savour = restClient('/api/v1/savour');
const EMPTY_PIECE = { name: '', category: 'TOP', colour: '', style: '', warmth: '' };

export default function Savour({ user }) {
  const [closet, setCloset] = useState(null);
  const [loadError, setLoadError] = useState(null);
  const [view, setView] = useState('looks');
  const [error, setError] = useState('');

  const load = () => { setLoadError(null); savour('').then(setCloset).catch(setLoadError); };
  useEffect(load, []);

  if (!closet) return loadError ? <ErrorState title="Savour didn’t load" error={loadError} onRetry={load} /> : <Loading label="Opening your wardrobe…" />;

  const update = patch => setCloset(current => ({ ...current, ...patch }));
  const tabs = [
    { id: 'looks', label: 'Get a look' },
    { id: 'wardrobe', label: 'Wardrobe', badge: closet.items.length || undefined },
    { id: 'saved', label: 'Saved looks', badge: closet.saved.length || undefined },
    { id: 'taste', label: 'Your taste' },
  ];

  return <section className="savour">
    <div className="savour-hero">
      <p className="eyebrow">SAVOUR · YOUR AI STYLIST</p>
      <h1>Savour life{user?.name ? `, ${user.name.split(' ')[0]}` : ''}.</h1>
      <p>Say where you are going, the weather and how you want to feel. Savour puts together looks from the clothes you own, tells you why, and learns from what you love.</p>
    </div>
    {error && <Notice tone="error" onDismiss={() => setError('')}>{error}</Notice>}
    <Tabs items={tabs} value={view} onChange={setView} label="Savour sections" />
    {view === 'looks' && <LookMaker closet={closet} onSaved={saved => update({ saved })} onError={setError} onOpenWardrobe={() => setView('wardrobe')} />}
    {view === 'wardrobe' && <Wardrobe closet={closet} onItems={items => update({ items })} onError={setError} />}
    {view === 'saved' && <SavedLooks closet={closet} onSaved={saved => update({ saved })} onError={setError} onMake={() => setView('looks')} />}
    {view === 'taste' && <Taste closet={closet} onPreferences={preferences => update({ preferences })} onError={setError} />}
  </section>;
}

function LookMaker({ closet, onSaved, onError, onOpenWardrobe }) {
  const { options, ai } = closet;
  const [ask, setAsk] = useForm({ occasion: 'CASUAL', weather: 'MILD', mood: 'CALM', note: '', useAi: false });
  const [result, setResult] = useState(null);
  const [busy, setBusy] = useState(false);
  const [verdicts, setVerdicts] = useState({});
  const gaps = wardrobeGaps(closet.items);

  async function suggest(event) {
    event.preventDefault();
    setBusy(true);
    try { setResult(await savour('/looks', { method: 'POST', body: ask })); setVerdicts({}); onError(''); }
    catch (e) { onError(e.message); }
    finally { setBusy(false); }
  }

  async function judge(look, verdict) {
    try {
      onSaved(await savour('/looks/feedback', { method: 'POST', body: { look, occasion: ask.occasion, verdict } }));
      setVerdicts(current => ({ ...current, [look.key]: verdict }));
    } catch (e) { onError(e.message); }
  }

  return <>
    <Panel as="form" className="savour-ask" onSubmit={suggest}>
      <SectionHeading eyebrow="WHAT IS IT FOR?" title="Get a look" level={2} />
      <div className="savour-choices">
        <div><span className="ui-label">Occasion</span><Segmented label="Occasion" options={options.occasions} value={ask.occasion} onChange={setAsk('occasion')} /></div>
        <div><span className="ui-label">Weather</span><Segmented label="Weather" options={options.weather} value={ask.weather} onChange={setAsk('weather')} /></div>
        <div><span className="ui-label">How do you want to feel?</span><Segmented label="Mood" options={options.moods} value={ask.mood} onChange={setAsk('mood')} /></div>
      </div>
      <Field label="Anything else?" optional maxLength={300} placeholder="e.g. a lot of walking, dinner by the sea" value={ask.note} onChange={setAsk('note')} />
      {ai.available && <Choice checked={ask.useAi} onChange={e => setAsk('useAi')(e.target.checked)}>
        Ask the AI stylist. Your wardrobe list, taste and this request go to {ai.sharesWith}; no name, email or photo.
      </Choice>}
      {closet.items.length === 0 && <p className="savour-hint">Your wardrobe is empty, so you will get a starter list. <Button variant="link" onClick={onOpenWardrobe}>Add your clothes</Button> for looks from what you own.</p>}
      {closet.items.length > 0 && gaps.length > 0 && <p className="savour-hint">For full outfits add {gaps.join(', ')}.</p>}
      <Button type="submit" disabled={busy}>{busy ? 'Putting looks together…' : 'Show me looks'}</Button>
    </Panel>

    {result && <div className="savour-results" aria-live="polite">
      {result.notice && <Notice>{result.notice}</Notice>}
      <p className="savour-source">{sourceText(result.source, ai.sharesWith)}</p>
      <div className="savour-looks">
        {result.looks.map(look => <LookCard key={look.key} look={look} verdict={verdicts[look.key]} onJudge={verdict => judge(look, verdict)} />)}
      </div>
    </div>}
  </>;
}

function LookCard({ look, verdict, onJudge, onRemove }) {
  const { toAdd } = lookSummary(look);
  return <Panel as="article" className="savour-look">
    <div className="savour-look-head">
      <h3>{look.title}</h3>
      {look.source === 'AI' && <Pill tone="soft">AI</Pill>}
    </div>
    <ul className="savour-pieces">
      {look.pieces.map((piece, index) => <li key={piece.itemId || `${piece.name}-${index}`} className={piece.itemId ? '' : 'to-add'}>
        {piece.colour && <span className="savour-swatch" aria-hidden="true" style={{ background: swatch(piece.colour) }} />}
        <span>{piece.name}</span>
        {!piece.itemId && <small>to add</small>}
      </li>)}
    </ul>
    {look.why?.length > 0 && <ul className="savour-why">{look.why.map(reason => <li key={reason}>{reason}</li>)}</ul>}
    {look.tip && <p className="savour-tip">{look.tip}</p>}
    {toAdd.length > 0 && look.pieces.some(piece => piece.itemId) && <small className="savour-hint">Not in your wardrobe yet: {toAdd.join(', ')}.</small>}
    <div className="savour-actions">
      {onJudge && !verdict && <>
        <Button onClick={() => onJudge('LOVE')}>Love it</Button>
        <Button variant="quiet" onClick={() => onJudge('NOT_ME')}>Not me</Button>
      </>}
      {verdict === 'LOVE' && <Pill tone="good">Saved to your looks</Pill>}
      {verdict === 'NOT_ME' && <Pill tone="muted">Noted, Savour will suggest something else</Pill>}
      {onRemove && <Button variant="quiet" onClick={onRemove}>Remove</Button>}
    </div>
  </Panel>;
}

function Wardrobe({ closet, onItems, onError }) {
  const { options, items } = closet;
  const [piece, setPiece, reset] = useForm(EMPTY_PIECE);
  const [busy, setBusy] = useState(false);

  async function add(event) {
    event.preventDefault();
    setBusy(true);
    try {
      const body = { ...piece, style: piece.style || null, warmth: piece.warmth || null, colour: piece.colour || null };
      const item = await savour('/items', { method: 'POST', body });
      onItems([...items, item]);
      reset();
      onError('');
    } catch (e) { onError(e.message); }
    finally { setBusy(false); }
  }

  async function remove(id) {
    try { await savour(`/items/${encodeURIComponent(id)}`, { method: 'DELETE' }); onItems(items.filter(item => item.id !== id)); }
    catch (e) { onError(e.message); }
  }

  return <>
    <Panel as="form" onSubmit={add} className="savour-add">
      <SectionHeading eyebrow="YOUR WARDROBE" title="Add a piece you own" lead="A few words are enough. Savour only ever suggests what is on this list, plus plain pieces you might add." level={2} />
      <FormGrid>
        <Field label="What is it?" required maxLength={60} placeholder="e.g. white linen shirt" value={piece.name} onChange={setPiece('name')} />
        <Field label="Kind" as="select" value={piece.category} onChange={setPiece('category')}>
          {options.categories.map(option => <option key={option.id} value={option.id}>{option.label}</option>)}
        </Field>
        <Field label="Colour" optional maxLength={30} placeholder="e.g. navy" value={piece.colour} onChange={setPiece('colour')} />
        <Field label="Style" optional as="select" value={piece.style} onChange={setPiece('style')}>
          <option value="">Not sure</option>
          {options.styles.map(option => <option key={option.id} value={option.id}>{option.label}</option>)}
        </Field>
        <Field label="Warmth" optional as="select" value={piece.warmth} onChange={setPiece('warmth')}>
          <option value="">Not sure</option>
          {options.warmth.map(option => <option key={option.id} value={option.id}>{option.label}</option>)}
        </Field>
      </FormGrid>
      <Button type="submit" disabled={busy || !piece.name.trim()}>{busy ? 'Adding…' : 'Add to wardrobe'}</Button>
    </Panel>

    {items.length === 0 ? <EmptyState title="Your wardrobe is empty.">Start with what you wear most: two tops, one pair of trousers, your everyday shoes.</EmptyState>
      : groupByCategory(items, options.categories).map(group => <Panel key={group.id} className="savour-group">
        <h3>{group.label} <small>{group.items.length}</small></h3>
        <ul className="savour-items">
          {group.items.map(item => <li key={item.id}>
            {item.colour && <span className="savour-swatch" aria-hidden="true" style={{ background: swatch(item.colour) }} />}
            <span className="savour-item-text"><span className="savour-item-name">{item.name}</span>
              <small>{[item.colour, labelOf(options.styles, item.style), labelOf(options.warmth, item.warmth)].filter(Boolean).join(' · ')}</small></span>
            <Button variant="link" aria-label={`Remove ${item.name}`} onClick={() => remove(item.id)}>Remove</Button>
          </li>)}
        </ul>
      </Panel>)}
  </>;
}

function SavedLooks({ closet, onSaved, onError, onMake }) {
  async function remove(id) {
    try { await savour(`/looks/${encodeURIComponent(id)}`, { method: 'DELETE' }); onSaved(closet.saved.filter(saved => saved.id !== id)); }
    catch (e) { onError(e.message); }
  }
  if (closet.saved.length === 0) return <EmptyState title="No saved looks yet." action={<Button onClick={onMake}>Get a look</Button>}>Press “Love it” on a look and it is kept here.</EmptyState>;
  return <div className="savour-looks">
    {closet.saved.map(saved => <div key={saved.id}>
      <small className="savour-saved-for">{saved.occasion ? labelOf(closet.options.occasions, saved.occasion) : 'Saved'}</small>
      <LookCard look={saved.look} onRemove={() => remove(saved.id)} />
    </div>)}
  </div>;
}

function Taste({ closet, onPreferences, onError }) {
  const { options, preferences } = closet;
  const [styles, setStyles] = useState(preferences.styles);
  const [colours, setColours] = useState(preferences.avoidColours.join(', '));
  const [saved, setSaved] = useState(false);

  const toggle = id => { setSaved(false); setStyles(current => current.includes(id) ? current.filter(s => s !== id) : [...current, id]); };

  async function save(event) {
    event.preventDefault();
    try {
      onPreferences(await savour('/preferences', { method: 'PUT', body: { styles, avoidColours: parseColours(colours), note: preferences.note } }));
      setSaved(true);
      onError('');
    } catch (e) { onError(e.message); }
  }

  return <Panel as="form" onSubmit={save} className="savour-taste">
    <SectionHeading eyebrow="YOUR TASTE" title="What feels like you?" lead="Savour leans towards these styles and never suggests colours you avoid. Each “Love it” and “Not me” teaches it more." level={2} />
    <fieldset className="savour-styles">
      <legend className="ui-label">Styles you like</legend>
      {options.styles.map(option => <Choice key={option.id} checked={styles.includes(option.id)} onChange={() => toggle(option.id)}>{option.label}</Choice>)}
    </fieldset>
    <Field label="Colours you avoid" optional hint="Separate with commas, e.g. orange, lime" value={colours} onChange={e => { setSaved(false); setColours(e.target.value); }} />
    <div className="savour-actions">
      <Button type="submit">Save taste</Button>
      {saved && <Pill tone="good">Saved</Pill>}
    </div>
  </Panel>;
}

/** Fashion colour names the browser does not know, or knows in a harsher tone. */
const SWATCHES = { brown: '#7b4a2a', camel: '#c19a6b', cream: '#f3ead3', denim: '#3b5f8a', burgundy: '#7a1f2b', mustard: '#d4a72c', charcoal: '#36454f', blush: '#e8b4b0', rust: '#b7472a', sand: '#d8c3a0', nude: '#e3bc9a' };

/** A best-effort colour for the little dot next to a piece: a known fashion colour, a CSS colour name, else neutral. */
function swatch(colour) {
  const name = (colour || '').trim().toLowerCase().replace(/\s+/g, '');
  if (SWATCHES[name]) return SWATCHES[name];
  if (globalThis.CSS?.supports?.('color', name)) return name;
  return 'var(--line)';
}
