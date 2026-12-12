import React from 'react';
import { BRAND } from './brand.jsx';
import { OWNER_TOOLS, PRODUCTS, initials } from './app/config.js';
import { Menu, MenuSection } from './ui/index.jsx';

/** The brand lockup: the product name with "by Deepwater" under it, or just the parent brand. */
export function Brand({ product }) {
  const parent = BRAND.name;
  return <span className="brand"><img src={BRAND.mark} alt="" width="40" height="40" />
    <span className="brand-text"><b>{product || parent}</b>{product && <small>by {parent}</small>}</span></span>;
}

/**
 * Where to go: Home, then each product with the word for what it is under its name, then (for the
 * owner only) the AI workspace. One quiet segmented control; on a phone it scrolls sideways.
 */
export function ProductSwitch({ value, onChange, owner = false }) {
  const items = [{ id: 'home', name: 'Home', hint: 'All' }, ...PRODUCTS, ...(owner ? OWNER_TOOLS.map(tool => ({ ...tool, name: 'Workspace' })) : [])];
  return <nav className="product-switch" aria-label="Main">
    {items.map(option => <button key={option.id} type="button" className={`nav-${option.id}`} aria-pressed={value === option.id} onClick={() => onChange(option.id)}>
      <b>{option.name}</b><small>{option.hint}</small></button>)}
  </nav>;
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
        <span className="account-label">{user.name}</span>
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

/** The signed-in header. */
export default function AppHeader({ product, onProduct, productLabel, owner, user, profileOpen, onProfile, onSignOut, accountExtras, onCourse, courseOpen }) {
  return <header className="site-header">
    <button type="button" className="brand-home" aria-label="Home" onClick={() => onProduct('home')}><Brand product={productLabel} /></button>
    <ProductSwitch value={product} onChange={onProduct} owner={owner} />
    <AccountMenu user={user} profileOpen={profileOpen} onProfile={onProfile} onSignOut={onSignOut} onCourse={onCourse} courseOpen={courseOpen}>{accountExtras}</AccountMenu>
  </header>;
}
