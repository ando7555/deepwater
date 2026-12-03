import React, { useEffect, useState } from 'react';
import { request } from '../app/http.js';
import { Loading, Notice, Panel } from '../ui/index.jsx';
import { trustedHeadline, whenText } from './amberTools.js';

/**
 * The page a trusted friend opens from an Amber safety link (?safe=<token>). No account needed: the link is the key.
 * It shows where and when their friend meets someone, who (first name, age, city), and whether they checked in safe.
 */
export default function SafetyCheck({ token }) {
  const [view, setView] = useState(null);
  const [error, setError] = useState('');
  useEffect(() => {
    const load = () => request(`/api/v1/amber/safety-links/${encodeURIComponent(token)}`, { auth: false })
      .then(next => { setView(next); setError(''); })
      .catch(e => setError(e.status === 404 ? 'This safety link does not exist or has expired.' : e.message));
    load();
    // The check-in can come at any moment, so the page looks again every minute.
    const timer = setInterval(load, 60000);
    return () => clearInterval(timer);
  }, [token]);

  return <main className="amber-app safety-check">
    <p className="eyebrow">AMBER · SAFETY LINK</p>
    {!view && !error && <Loading label="Loading the plan…" />}
    {error && <Notice tone="error">{error}</Notice>}
    {view && <Panel className={`amber-card safety-state ${view.state.toLowerCase()}`}>
      <h1>{trustedHeadline(view)}</h1>
      <dl className="amber-facts">
        <dt>Meeting</dt><dd>{view.meetingName ? `${view.meetingName}${view.meetingAge ? `, ${view.meetingAge}` : ''}${view.meetingCity ? `, from ${view.meetingCity}` : ''}` : 'Someone from Amber'}</dd>
        <dt>Where</dt><dd>{view.place}</dd>
        <dt>When</dt><dd>{whenText(view.startsAt)}</dd>
        <dt>Check-in</dt><dd>{view.checkedInAt ? `Home safe at ${whenText(view.checkedInAt)}` : `Planned by ${whenText(view.checkInBy)}`}</dd>
      </dl>
      <p className="amber-note">{view.friendName} shared this with you so someone knows where they are. If you are worried and cannot reach them, call the local emergency number (112 in the EU).</p>
    </Panel>}
  </main>;
}
