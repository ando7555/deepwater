import React, { useLayoutEffect, useRef, useState } from 'react';
import { BRAND } from './brand.jsx';
import { initials, navScreens } from './app/config.js';
import { firstName, navFit } from './app/navFit.js';
import { Icon, Menu, MenuSection } from './ui/index.jsx';

/** The brand lockup: the product name with "by Deepwater" under it, or just the parent brand. */
export function Brand({ product }) {
  const parent = BRAND.name;
  return <span className="brand"><img src={BRAND.mark} alt="" width="40" height="40" />
    <span className="brand-text"><b>{product || parent}</b>{product && <small>by {parent}</small>}</span></span>;
}

/**
 * Measures the nav's room and picks 'full', 'active' or 'icons' (see app/navFit.js). A hidden copy with every label
 * is what gets measured, so the choice never depends on what is shown now and cannot flicker.
 */
function useNavFit(options, value) {
  const room = useRef(null);
  const ruler = useRef(null);
  const [fit, setFit] = useState('full');
  const activeIndex = options.findIndex(option => option.id === value);
  useLayoutEffect(() => {
    const box = room.current, copy = ruler.current;
    if (!box || !copy || typeof ResizeObserver === 'undefined') return undefined;
    const measure = () => {
      const buttons = [...copy.querySelectorAll('button')];
      const items = buttons.map(button => {
        const label = button.querySelector('b');
        const gap = parseFloat(getComputedStyle(button).columnGap) || 0;
        return { full: button.offsetWidth, label: (label?.offsetWidth ?? 0) + gap };
      });
      const chrome = copy.offsetWidth - items.reduce((sum, item) => sum + item.full, 0);
      setFit(navFit({ available: box.clientWidth, items, activeIndex, chrome }));
    };
    measure();
    const observer = new ResizeObserver(measure);
    observer.observe(box);
    document.fonts?.ready?.then(measure).catch(() => {});
    return () => observer.disconnect();
  }, [activeIndex, options.length]);
  return { room, ruler, fit };
}

/**
 * Where to go: every screen from SCREENS in app/config.js (Home, the products, Knowledge, and the owner's
 * workspace), each as an icon and a short name. On a wide screen it sits in the header and drops labels only
 * when they do not fit; on a phone it is a tab bar at the bottom of the screen, in reach of the thumb.
 */
export function ProductSwitch({ value, onChange, owner = false }) {
  const options = navScreens({ owner });
  const { room, ruler, fit } = useNavFit(options, value);
  const buttons = (live) => options.map(option => <button key={option.id} type="button" className={`nav-${option.id}`}
    title={option.name} aria-label={live ? option.name : undefined} tabIndex={live ? undefined : -1}
    aria-pressed={live ? value === option.id : undefined} aria-current={live && value === option.id ? 'page' : undefined}
    onClick={live ? () => onChange(option.id) : undefined}>
    <Icon name={option.icon} size={18} /><b>{option.short || option.name}</b></button>);
  return <div className="site-nav" ref={room}>
    <nav className="product-switch" aria-label="Main" data-fit={fit}>{buttons(true)}</nav>
    <div className="product-switch nav-ruler" ref={ruler} aria-hidden="true" inert>{buttons(false)}</div>
  </div>;
}

/**
 * The account corner. Profile and sign-out live in one menu behind the avatar, so the
 * header keeps three things: where you are, which product, and you. `children` go before the menu
 * (for example an "Ask AI" button).
 */
export function AccountMenu({ user, profileOpen, onProfile, onSignOut, onCourse, courseOpen, children }) {
  return <div className="account">
    {children}
    <Menu label={`Account and settings for ${user.name}`} className="account-menu"
      summary={<span className={`account-chip${profileOpen ? ' active' : ''}`}>
        <span className="account-avatar" aria-hidden="true">{initials(user.name)}</span>
        <span className="account-label">{firstName(user.name)}</span>
        <span className="account-caret" aria-hidden="true" /></span>}>
      <MenuSection>
        <b className="ui-menu-name">{user.name}</b>
        <span className="ui-menu-email">{user.email}</span>
      </MenuSection>
      <button type="button" className="ui-menu-item" data-menu-close aria-current={profileOpen ? 'page' : undefined} onClick={onProfile}>Your profile</button>
      {onCourse && <button type="button" className="ui-menu-item" data-menu-close aria-current={courseOpen ? 'page' : undefined} onClick={onCourse}>Your course</button>}
      <button type="button" className="ui-menu-item" data-menu-close onClick={onSignOut}>Sign out</button>
    </Menu>
  </div>;
}

/** The "Ask AI" button in the header: icon and label, or the icon alone on a phone. */
export function AskButton({ active, onClick }) {
  return <button type="button" className="ask-header" aria-label="Ask AI" aria-pressed={active} onClick={onClick}>
    <Icon name="ask" size={18} /><span className="ask-header-text">Ask AI</span></button>;
}

/** The signed-in header: brand, navigation, and Ask AI with the account menu, in three columns that never overlap. */
export default function AppHeader({ product, onProduct, owner, user, profileOpen, onProfile, onSignOut, accountExtras, onCourse, courseOpen }) {
  return <header className="site-header">
    <button type="button" className="brand-home" aria-label="Deepwater home" onClick={() => onProduct('home')}><Brand /></button>
    <ProductSwitch value={product} onChange={onProduct} owner={owner} />
    <AccountMenu user={user} profileOpen={profileOpen} onProfile={onProfile} onSignOut={onSignOut} onCourse={onCourse} courseOpen={courseOpen}>{accountExtras}</AccountMenu>
  </header>;
}
