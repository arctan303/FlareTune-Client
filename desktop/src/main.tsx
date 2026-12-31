import React from 'react';
import ReactDOM from 'react-dom/client';
import App from './App';
import { initI18n, waitForCatalog } from './i18n';
import './index.css';

// Resolve the active catalog before the first React render so neither the
// main window nor the initial native tray/taskbar strings flash English.
initI18n();

void waitForCatalog().finally(() => {
  ReactDOM.createRoot(document.getElementById('root') as HTMLElement).render(
    <React.StrictMode>
      <App />
    </React.StrictMode>
  );
});
