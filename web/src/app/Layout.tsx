import { useEffect, useRef, useState } from 'react';
import { Link, NavLink, Outlet, ScrollRestoration, useLocation } from 'react-router';
import { Logo } from '../ui/Logo';
import { useConsole } from './console';
import './Layout.css';

const SECTIONS = [
  { path: '/check', name: 'Check', admin: false },
  { path: '/expand', name: 'Expand', admin: false },
  { path: '/relationships', name: 'Relationships', admin: false },
  { path: '/schema', name: 'Schema', admin: false },
  { path: '/watch', name: 'Watch', admin: false },
  { path: '/audit', name: 'Audit log', admin: true },
  { path: '/keys', name: 'Keys', admin: true },
];

export function Layout() {
  const { me, sample, can, signOut } = useConsole();
  const { pathname } = useLocation();
  // The menu of a phone belongs to the page on which it was opened, so it closes by going somewhere.
  const [menuOn, setMenuOn] = useState<string | null>(null);
  const open = menuOn === pathname;
  const main = useRef<HTMLElement>(null);
  const shown = useRef(pathname);

  // A new page starts at its beginning for the keyboard and for screen readers too.
  useEffect(() => {
    if (shown.current === pathname) return;
    shown.current = pathname;
    main.current?.focus({ preventScroll: true });
  }, [pathname]);

  return (
    <>
      <a className="skip" href="#main">
        Skip to content
      </a>
      <header className={open ? 'top open' : 'top'}>
        <div className="top-inner">
          <Link to="/check" className="top-logo" aria-label="Wayleave, check">
            <Logo />
          </Link>
          <nav id="nav" className="top-nav" aria-label="Main">
            {SECTIONS.filter(({ admin }) => !admin || can('ADMIN')).map(({ path, name }) => (
              <NavLink
                key={path}
                to={path}
                data-text={name}
                onClick={() => {
                  setMenuOn(null);
                }}
              >
                {name}
              </NavLink>
            ))}
          </nav>
          {sample && <span className="top-tag">Sample data</span>}
          <div className="top-who">
            <span title={`Key “${me.keyName}”, ${me.role.toLowerCase()}`}>
              Tenant <b>{me.tenant}</b>
              <span className="top-key">
                {me.role.toLowerCase()} key “{me.keyName}”
              </span>
            </span>
            <button type="button" className="top-out" onClick={signOut}>
              Sign out
            </button>
          </div>
          <button
            type="button"
            className="top-menu"
            aria-controls="nav"
            aria-expanded={open}
            onClick={() => {
              setMenuOn(open ? null : pathname);
            }}
          >
            {open ? 'Close' : 'Menu'}
          </button>
        </div>
      </header>
      <main id="main" ref={main} tabIndex={-1} className="page">
        <Outlet />
      </main>
      <ScrollRestoration />
    </>
  );
}
