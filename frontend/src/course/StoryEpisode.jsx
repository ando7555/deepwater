import React, { useState } from 'react';
import { canSpeak, speak } from '../speech.js';
import { Button, Icon } from '../ui/index.jsx';

/**
 * Opens a course lesson with its episode of the language's running story: the text in the language you learn,
 * a play button, and the English translation behind a tap so you try to understand it first.
 */
export default function StoryEpisode({ story, languageCode }) {
  const [shown, setShown] = useState(false);
  if (!story) return null;
  return (
    <section className="story-episode" aria-label={`Story: ${story.title}`}>
      <div className="story-episode-head">
        <span className="eyebrow"><Icon name="story" size={16} /> STORY</span>
        <h3>{story.title}</h3>
      </div>
      <p className="story-episode-text" lang={languageCode}>{story.text}</p>
      <div className="story-episode-actions">
        {canSpeak && <Button variant="quiet" aria-label="Play the story" onClick={() => speak(story.text, languageCode)}><Icon name="play" size={16} /> Play</Button>}
        <Button variant="quiet" aria-expanded={shown} onClick={() => setShown(!shown)}>{shown ? 'Hide English' : 'English'}</Button>
      </div>
      {shown && <p className="story-episode-translation">{story.translation}</p>}
    </section>
  );
}
