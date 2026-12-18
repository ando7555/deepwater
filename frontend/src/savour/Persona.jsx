import React, { useRef, useState } from 'react';
import { Button, Icon, Segmented } from '../ui/index.jsx';
import { PERSONA_COLOURS, PERSONA_ZONES, SHOP_LINKS } from '../app/content.js';
import { dress, labelOf, shopLinks, swatch, wearIn } from './savourTools.js';

/*
 * Savour's 3D persona: a neutral mannequin that wears the look. Drag (or use the turn buttons) to rotate it; tap a
 * body zone to change what is worn there: another kind (top or dress), a piece from your wardrobe, or a new colour.
 * Every piece gets shop links (SHOP_LINKS in content.js). The figure is drawn in layers at different depths, so
 * turning it shows real parallax; no 3D library is needed.
 */

const TURN_STEP = 30;
const MAX_TURN = 60;

export default function Persona({ look, categories, wardrobe = [], onChange, readOnly = false }) {
  const [angle, setAngle] = useState(-18);
  const [zoneId, setZoneId] = useState(null);
  const drag = useRef(null);
  const worn = dress(look, PERSONA_ZONES);
  const zone = PERSONA_ZONES.find(z => z.id === zoneId);
  const turn = delta => setAngle(current => Math.max(-MAX_TURN, Math.min(MAX_TURN, current + delta)));

  const onPointerDown = event => { drag.current = { x: event.clientX, angle }; };
  const onPointerMove = event => {
    if (!drag.current) return;
    setAngle(Math.max(-MAX_TURN, Math.min(MAX_TURN, drag.current.angle + (event.clientX - drag.current.x) / 2)));
  };
  const endDrag = () => { drag.current = null; };

  const pick = id => setZoneId(current => current === id ? null : id);
  const fill = id => worn[id]?.colour ? swatch(worn[id].colour) : null;
  const zoneProps = id => {
    const z = PERSONA_ZONES.find(entry => entry.id === id);
    const piece = worn[id];
    return {
      className: `persona-zone${piece ? '' : ' empty'}${zoneId === id ? ' selected' : ''}`,
      role: 'button',
      tabIndex: 0,
      'aria-label': `${z.label}: ${piece ? piece.name : 'nothing'}. ${readOnly ? 'Show shop links' : 'Change'}`,
      'aria-pressed': zoneId === id,
      onClick: () => pick(id),
      onKeyDown: event => { if (event.key === 'Enter' || event.key === ' ') { event.preventDefault(); pick(id); } },
      style: fill(id) ? { '--piece': fill(id) } : undefined,
    };
  };
  const dressOn = worn.body?.category === 'DRESS';

  return <div className="persona">
    <div className="persona-stage" onPointerDown={onPointerDown} onPointerMove={onPointerMove} onPointerUp={endDrag} onPointerLeave={endDrag}>
      <div className="persona-figure" style={{ transform: `rotateY(${angle}deg)` }}>
        {/* back layer: the mannequin */}
        <svg className="persona-layer persona-body" viewBox="0 0 200 420" aria-hidden="true">
          <circle cx="100" cy="44" r="22" />
          <rect x="92" y="62" width="16" height="16" rx="6" />
          <path d="M62 84 Q100 72 138 84 L146 214 Q100 222 54 214 Z" />
          <path d="M60 88 L42 200 L52 204 L70 110 Z M140 88 L158 200 L148 204 L130 110 Z" />
          <path d="M70 212 L96 212 L94 372 L76 372 Z M104 212 L130 212 L124 372 L106 372 Z" />
        </svg>
        {/* middle layer: what is worn on the body */}
        <svg className="persona-layer persona-clothes" viewBox="0 0 200 420">
          {dressOn
            ? <g {...zoneProps('body')}><path d="M62 84 Q100 74 138 84 L142 190 L162 300 Q100 316 38 300 L58 190 Z" /></g>
            : <>
              <g {...zoneProps('body')}><path d="M60 84 Q100 72 140 84 L146 210 Q100 220 54 210 Z M60 88 L44 168 L58 172 L72 112 Z M140 88 L156 168 L142 172 L128 112 Z" /></g>
              <g {...zoneProps('legs')}><path d="M56 206 Q100 216 144 206 L130 372 L106 372 L100 246 L94 372 L70 372 Z" /></g>
            </>}
          <g {...zoneProps('feet')}><path d="M66 370 h32 v12 q0 6 -6 6 h-34 q-6 0 -4 -8 Z M102 370 h32 l8 10 q2 8 -4 8 h-30 q-6 0 -6 -6 Z" /></g>
        </svg>
        {/* front layer: jacket and accessory, closest to you */}
        <svg className="persona-layer persona-front" viewBox="0 0 200 420">
          <g {...zoneProps('outer')}><path d="M58 82 Q78 76 92 80 L90 226 L52 222 Z M142 82 Q122 76 108 80 L110 226 L148 222 Z M58 86 L38 206 L52 210 L70 112 Z M142 86 L162 206 L148 210 L130 112 Z" /></g>
          <g {...zoneProps('head')}><path d="M70 30 Q100 -4 130 30 L130 34 L146 36 Q100 46 54 36 L70 34 Z" /></g>
        </svg>
      </div>
      <div className="persona-floor" aria-hidden="true" />
    </div>
    <div className="persona-turn">
      <Button variant="quiet" aria-label="Turn left" onClick={() => turn(-TURN_STEP)}><Icon name="turnLeft" /></Button>
      <small>{readOnly ? 'Tap a piece for shop links' : 'Tap a piece to change it'}</small>
      <Button variant="quiet" aria-label="Turn right" onClick={() => turn(TURN_STEP)}><Icon name="turnRight" /></Button>
    </div>
    <div className="persona-zones" role="group" aria-label="Body zones">
      {PERSONA_ZONES.map(z => <button type="button" key={z.id} aria-pressed={zoneId === z.id} className={worn[z.id] ? 'worn' : ''} onClick={() => pick(z.id)}>
        <span className="savour-swatch" aria-hidden="true" style={{ background: fill(z.id) || 'transparent' }} />{z.label}
      </button>)}
    </div>
    {zone && <ZoneEditor key={zone.id} zone={zone} piece={worn[zone.id]} categories={categories} wardrobe={wardrobe} readOnly={readOnly}
      onWear={piece => onChange?.(wearIn(look, zone.id, piece, PERSONA_ZONES))} onClose={() => setZoneId(null)} />}
  </div>;
}

function ZoneEditor({ zone, piece, categories, wardrobe, readOnly, onWear, onClose }) {
  const [kind, setKind] = useState(piece?.category && zone.kinds.includes(piece.category) ? piece.category : zone.kinds[0]);
  const owned = wardrobe.filter(item => item.category === kind);
  const kindLabel = labelOf(categories, kind);
  const links = shopLinks(piece, SHOP_LINKS, categories);
  const newPiece = colour => ({ itemId: null, name: plainName(piece, kind, kindLabel), category: kind, colour });

  return <div className="persona-editor" role="group" aria-label={`${zone.label} on the persona`}>
    <div className="persona-editor-head">
      <strong>{piece ? piece.name : zone.label}</strong>
      {piece && !piece.itemId && <small>to add</small>}
      <Button variant="link" onClick={onClose}>Done</Button>
    </div>
    {!readOnly && <>
      {zone.kinds.length > 1 && <Segmented label="Kind" value={kind} onChange={setKind}
        options={zone.kinds.map(id => ({ id, label: labelOf(categories, id) }))} />}
      {owned.length > 0 && <div className="persona-row">
        <span className="ui-label">Yours</span>
        <div className="persona-chips">
          {owned.map(item => <button type="button" key={item.id} aria-pressed={piece?.itemId === item.id}
            onClick={() => onWear({ itemId: item.id, name: item.name, category: item.category, colour: item.colour })}>
            {item.colour && <span className="savour-swatch" aria-hidden="true" style={{ background: swatch(item.colour) }} />}{item.name}
          </button>)}
        </div>
      </div>}
      <div className="persona-row">
        <span className="ui-label">New {kindLabel.toLowerCase()}</span>
        <div className="persona-colours">
          {PERSONA_COLOURS.map(colour => <button type="button" key={colour} aria-label={`${colour} ${kindLabel}`} title={colour}
            aria-pressed={!piece?.itemId && piece?.category === kind && piece?.colour === colour}
            style={{ background: swatch(colour) }} onClick={() => onWear(newPiece(colour))} />)}
        </div>
      </div>
      {piece && <Button variant="quiet" onClick={() => onWear(null)}>Take off</Button>}
    </>}
    {links.length > 0 && <div className="persona-row">
      <span className="ui-label"><Icon name="bag" size={14} /> Shop {piece.itemId ? 'similar' : ''}</span>
      <div className="persona-shops">
        {links.map(link => <a key={link.id} href={link.href} target="_blank" rel="noopener noreferrer">{link.label}</a>)}
      </div>
    </div>}
  </div>;
}

/** The name for a new piece: keep the old name when the kind is the same and the piece is not owned, else the kind. */
function plainName(piece, kind, kindLabel) {
  if (piece && !piece.itemId && piece.category === kind) return piece.name.replace(new RegExp(`^${piece.colour || ''}\\s*`, 'i'), '') || kindLabel.toLowerCase();
  return kindLabel.split(' / ')[0].toLowerCase();
}
