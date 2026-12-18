import React, { useEffect, useState } from 'react';
import DeepwaterMark3D from './DeepwaterMark3D.jsx';
import { Brand } from './AppHeader.jsx';
import { BRAND } from './brand.jsx';
import { PRODUCTS } from './app/config.js';
import { ProductGrid } from './Home.jsx';
import { API, request } from './app/http.js';
import { Notice } from './ui/index.jsx';
import { LIMITS } from './app/content.js';

/** Google sign-in can be hidden on a deployment that has no Google client (VITE_GOOGLE_SIGN_IN=off), such as a test copy. */
const GOOGLE_SIGN_IN = (typeof import.meta !== 'undefined' && import.meta.env ? import.meta.env.VITE_GOOGLE_SIGN_IN : undefined) !== 'off';

/**
 * The welcome page: the headline and what Deepwater offers on the left, create account or sign in on the right.
 * On a phone the form comes right after the headline, so nobody scrolls past every product card to sign up.
 */
export default function Auth({ onLogin, message, onChooseProduct }) {
  const [mode, setMode] = useState('register');
  const [name, setName] = useState('');
  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  const [phone, setPhone] = useState('');
  const [error, setError] = useState('');
  const [busy, setBusy] = useState(false);

  // Google sign-in returns here with a one-time code (or an error) that is exchanged for a session.
  useEffect(() => {
    const params = new URLSearchParams(window.location.search);
    const code = params.get('login_code');
    const googleError = params.get('login_error');
    if (!code && !googleError) return;
    window.history.replaceState({}, '', window.location.pathname);
    if (googleError) {
      setError(googleError === 'cancelled' ? 'Google sign-in was cancelled.' : 'Google sign-in did not complete. Please try again.');
      return;
    }
    setBusy(true);
    request('/api/v1/auth/google/exchange', { method: 'POST', body: { code }, auth: false })
      .then(onLogin)
      .catch(exchangeError => setError(exchangeError.kind === 'client' ? 'Google sign-in expired. Please try again.' : exchangeError.message))
      .finally(() => setBusy(false));
  }, []);

  async function submit(event) {
    event.preventDefault(); setError(''); setBusy(true);
    try {
      const endpoint = mode === 'register' ? 'register' : 'login';
      onLogin(await request(`/api/v1/auth/${endpoint}`, {
        method: 'POST', auth: false, body: mode === 'register' ? { name, email, password, phone } : { email, password },
      }));
    } catch (error) { setError(error.message); } finally { setBusy(false); }
  }

  return <main className="auth-shell">
    <header className="auth-header"><Brand /></header>
    <div className="auth-grid">
    <section className="pitch pitch-head" aria-labelledby="welcome-title">
      <DeepwaterMark3D size={200} label="Deepwater mark in 3D. Drag to turn it." />
      <h1 id="welcome-title">Learn the language.<br /><span>Land the job.</span></h1>
      <p className="pitch-lead">One account for {PRODUCTS.map(product => product.name).join(', ').replace(/, ([^,]*)$/, ' and $1')}.</p>
    </section>
    <section className="access panel" aria-labelledby="access-title">
    <h2 id="access-title">{mode === 'register' ? `Create your ${BRAND.name} account` : 'Welcome back'}</h2>
    <p className="access-sub">{mode === 'register' ? 'Free to start.' : 'Continue where you left off.'}</p>
    <form onSubmit={submit}>
      {mode === 'register' && <label>Your name<input required maxLength={LIMITS.personName} autoComplete="name" value={name} onChange={event => setName(event.target.value)} /></label>}
      <label>Email<input required type="email" autoComplete="email" value={email} onChange={event => setEmail(event.target.value)} /></label>
      {mode === 'register' && <label><span>Phone <small className="optional">optional</small></span><input type="tel" maxLength={LIMITS.phone} autoComplete="tel" placeholder="+45 12 34 56 78" value={phone} onChange={event => setPhone(event.target.value)} /><small>Only for your account. Never shown to others or used for marketing.</small></label>}
      <label>Password<input required type="password" minLength={LIMITS.passwordMin} maxLength={LIMITS.passwordMax} autoComplete={mode === 'register' ? 'new-password' : 'current-password'} value={password} onChange={event => setPassword(event.target.value)} /><small>Use {LIMITS.passwordMin}–{LIMITS.passwordMax} characters.</small></label>
      <button disabled={busy}>{busy ? 'Please wait…' : mode === 'register' ? 'Create account' : 'Sign in'}</button>
    </form>
    {error && <Notice tone="error">{error}</Notice>}
    {message && <Notice tone="good">{message}</Notice>}
    {GOOGLE_SIGN_IN && <>
      <div className="auth-divider"><span>or</span></div>
      <a href={`${API}/api/v1/auth/google`} className="google-btn">Continue with Google</a>
    </>}
    <button className="link" onClick={() => { setError(''); setMode(mode === 'register' ? 'login' : 'register'); }}>{mode === 'register' ? 'Already have an account? Sign in' : 'Create an account'}</button>
  </section>
    <section className="pitch pitch-more" aria-label="Products">
      <ProductGrid headingLevel={3} onOpen={id => { onChooseProduct(id); document.getElementById('access-title')?.scrollIntoView({ behavior: 'smooth' }); }} />
    </section>
    </div>
    <footer>{BRAND.name} · {BRAND.tagline}</footer>
    <div className="auth-ribbon" aria-hidden="true" />
  </main>;
}
