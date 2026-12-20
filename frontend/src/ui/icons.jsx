import React from 'react';

/*
 * One small icon set for the whole app (24 x 24, 1.8 px strokes, currentColor). Screens, nav items and tabs
 * name an icon by id; a tab with no `icon` uses TAB_ICONS[its id]. Add an icon here once and use it anywhere.
 */
const PATHS = {
  turnLeft: 'M4 12a8 8 0 1 0 2.5-5.8M4 4v4h4',
  turnRight: 'M20 12a8 8 0 1 1-2.5-5.8M20 4v4h-4',
  bag: 'M6 8h12l-1 12H7zM9 8a3 3 0 0 1 6 0',
  home: 'M3 11.5 12 4l9 7.5M5.5 9.5V20h13V9.5M10 20v-5.5h4V20',
  echo: 'M4 5h16v10H9l-5 4zM8 9h8M8 12h5',
  harbor: 'M4 8h16v11H4zM9 8V5.5h6V8M4 13h16',
  amber: 'M12 20s-7-4.4-7-10a4 4 0 0 1 7-2.6A4 4 0 0 1 19 10c0 5.6-7 10-7 10z',
  savour: 'M9 4 4 7l2 4 2-1v10h8V10l2 1 2-4-5-3a3 3 0 0 1-6 0z',
  knowledge: 'M4 5.5C6.5 4.5 9.5 4.5 12 6c2.5-1.5 5.5-1.5 8-.5V19c-2.5-1-5.5-1-8 .5-2.5-1.5-5.5-1.5-8-.5zM12 6v13.5',
  ask: 'M12 3l1.8 5.2L19 10l-5.2 1.8L12 17l-1.8-5.2L5 10l5.2-1.8zM18.5 16l.7 2 2 .7-2 .7-.7 2-.7-2-2-.7 2-.7z',
  workspace: 'M4 4h7v7H4zM13 4h7v7h-7zM4 13h7v7H4zM13 16.5h7M16.5 13v7',
  review: 'M20 12a8 8 0 1 1-2.3-5.6M20 4v4h-4',
  arrow: 'M5 12h14M13 6l6 6-6 6',
  back: 'M19 12H5M11 6l-6 6 6 6',
  today: 'M12 4v2M12 18v2M4 12h2M18 12h2M6.3 6.3l1.4 1.4M16.3 16.3l1.4 1.4M6.3 17.7l1.4-1.4M16.3 7.7l1.4-1.4M12 8.5a3.5 3.5 0 1 0 0 7 3.5 3.5 0 0 0 0-7z',
  practice: 'M12 3a9 9 0 1 0 0 18 9 9 0 0 0 0-18zM12 7.5a4.5 4.5 0 1 0 0 9 4.5 4.5 0 0 0 0-9zM12 11v2',
  writing: 'M4 20h4L19 9l-4-4L4 16zM13.5 6.5l4 4',
  cards: 'M7 4h11v13H7zM4 7v13h11',
  progress: 'M4 20V10M10 20V4M16 20v-7M22 20H2',
  exam: 'M7 3h10v18H7zM10 8h4M10 12h4M10 16h2',
  move: 'M3 14l18-7-6 13-3-6zM12 14l3-3',
  jobs: 'M4 8h16v11H4zM9 8V5.5h6V8',
  profile: 'M12 4a4 4 0 1 0 0 8 4 4 0 0 0 0-8zM4 20c1.5-3.5 4.5-5 8-5s6.5 1.5 8 5',
  applications: 'M5 4h14v16H5zM9 9l1.5 1.5L13 8M9 15h6',
  autoapply: 'M4 12l16-8-6 16-2.5-6.5zM11.5 13.5 20 4',
  discover: 'M12 3a9 9 0 1 0 0 18 9 9 0 0 0 0-18zM15.5 8.5l-2 5-5 2 2-5z',
  invitations: 'M3 6h18v12H3zM3 6l9 7 9-7',
  connections: 'M4 5h12v9H8l-4 3zM18 9h2v9l-3-2h-6v-2',
  looks: 'M12 3l1.8 5.2L19 10l-5.2 1.8L12 17l-1.8-5.2L5 10l5.2-1.8z',
  wardrobe: 'M12 5a2 2 0 1 1 2 2c-1 0-2 .8-2 2L3 17h18l-9-8',
  saved: 'M6 3h12v18l-6-4-6 4z',
  taste: 'M12 3l2.7 5.6 6.1.9-4.4 4.3 1 6.1-5.4-2.9-5.4 2.9 1-6.1L3.2 9.5l6.1-.9z',
  board: 'M4 4h4v16H4zM10 4h4v10h-4zM16 4h4v13h-4z',
  news: 'M4 5h13v14H6a2 2 0 0 1-2-2zM17 9h3v8a2 2 0 0 1-2 2M8 9h5M8 13h5',
  voice: 'M12 3a3 3 0 0 0-3 3v6a3 3 0 0 0 6 0V6a3 3 0 0 0-3-3zM5 11a7 7 0 0 0 14 0M12 18v3',
  new: 'M12 5v14M5 12h14',
  team: 'M9 5a3 3 0 1 0 0 6 3 3 0 0 0 0-6zM3 19c1-3 3.5-4.5 6-4.5s5 1.5 6 4.5M16 6a3 3 0 0 1 0 5.5M18 14.5c1.5.6 2.5 2 3 4.5',
  connect: 'M9 7V3M15 7V3M7 7h10v4a5 5 0 0 1-10 0zM12 16v5',
  learn: 'M3 9l9-5 9 5-9 5zM7 11v5c3 2 7 2 10 0v-5',
  work: 'M4 8h16v11H4zM9 8V5.5h6V8',
  people: 'M9 5a3 3 0 1 0 0 6 3 3 0 0 0 0-6zM3 19c1-3 3.5-4.5 6-4.5s5 1.5 6 4.5M16 6a3 3 0 0 1 0 5.5M18 14.5c1.5.6 2.5 2 3 4.5',
  style: 'M9 4 4 7l2 4 2-1v10h8V10l2 1 2-4-5-3a3 3 0 0 1-6 0z',
  play: 'M8 5v14l11-7z',
  story: 'M6 3h9l3 3v15H6zM14 3v4h4M9 11h6M9 15h6M9 19h3',
  pulse: 'M3 12h4l2-6 4 12 2-6h6',
  build: 'M14.5 4.5a4 4 0 0 0-5 5L4 15l5 5 5.5-5.5a4 4 0 0 0 5-5l-2.5 2.5-3-3z',
};

/** Tab ids across the app and the icon each one shows (Echo, Harbor, Amber, Savour, workspace tabs). */
export const TAB_ICONS = {
  today: 'today', practice: 'practice', writing: 'writing', cards: 'cards', progress: 'progress',
  move: 'move', jobs: 'jobs', profile: 'profile', applications: 'applications', autoapply: 'autoapply',
  discover: 'discover', invitations: 'invitations', connections: 'connections',
  looks: 'looks', wardrobe: 'wardrobe', saved: 'saved', taste: 'taste',
  story: 'story', pulse: 'pulse',
  board: 'board', news: 'news', voice: 'voice', new: 'new', team: 'team', connect: 'connect', roles: 'team',
};

export function hasIcon(name) {
  return Boolean(PATHS[name]);
}

/** <Icon name="home" />: decorative by default; pass `label` when the icon is the only thing that says what it is. */
export function Icon({ name, size = 20, label, className = '' }) {
  const d = PATHS[name];
  if (!d) return null;
  return <svg className={`icon ${className}`} width={size} height={size} viewBox="0 0 24 24" fill="none" stroke="currentColor"
    strokeWidth="1.8" strokeLinecap="round" strokeLinejoin="round" role={label ? 'img' : undefined}
    aria-label={label} aria-hidden={label ? undefined : 'true'} focusable="false"><path d={d} /></svg>;
}
