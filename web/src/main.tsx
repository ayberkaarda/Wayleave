import { createRoot } from 'react-dom/client';
import './styles/fonts.css';
import './styles/tokens.css';
import './styles/base.css';
import './ui/controls.css';
import './ui/page.css';
import './ui/table.css';
import { App } from './app/App';
import { StartFailed } from './app/StartFailed';
import { loadConfig } from './config';

async function start() {
  // Asked for early, because the first text appears only after the settings.
  void document.fonts.load('1rem Overpass');
  const root = createRoot(document.getElementById('root') as HTMLElement);
  try {
    root.render(<App config={await loadConfig()} />);
  } catch {
    root.render(<StartFailed />);
  }
}

void start();
