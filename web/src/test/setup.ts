import '@testing-library/jest-dom/vitest';
import { cleanup } from '@testing-library/react';
import { afterAll, afterEach, beforeAll, vi } from 'vitest';
import { service } from './service';

beforeAll(() => {
  service.listen();
});
afterEach(() => {
  cleanup();
  service.resetHandlers();
  sessionStorage.clear();
  localStorage.clear();
  window.history.replaceState(null, '', '/');
});
afterAll(() => {
  service.close();
});

// jsdom has no layout, so every test sees the page of a wide screen.
window.matchMedia = vi.fn((media: string) =>
  Object.assign(new EventTarget(), {
    media,
    matches: false,
    onchange: null,
    addListener: () => undefined,
    removeListener: () => undefined,
  }),
);
// jsdom knows the element but cannot open it.
HTMLDialogElement.prototype.showModal = function () {
  this.open = true;
};
window.scrollTo = () => undefined;
