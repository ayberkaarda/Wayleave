import { Navigate, type RouteObject } from 'react-router';
import { AuditPage } from '../audit/AuditPage';
import { CheckPage } from '../checks/CheckPage';
import { ExpandPage } from '../expand/ExpandPage';
import { KeysPage } from '../keys/KeysPage';
import { RelationshipsPage } from '../relationships/RelationshipsPage';
import { DraftPage } from '../schema/DraftPage';
import { PreviewPage } from '../schema/PreviewPage';
import { SchemaPage } from '../schema/SchemaPage';
import { WatchPage } from '../watch/WatchPage';
import { Layout } from './Layout';
import { AdminOnly } from './AdminOnly';
import { PageCrashed, PageNotFound } from './PageNotFound';

export const routes: RouteObject[] = [
  {
    element: <Layout />,
    errorElement: <PageCrashed />,
    children: [
      { path: '/', element: <Navigate to="/check" replace /> },
      { path: '/check', element: <CheckPage /> },
      { path: '/expand', element: <ExpandPage /> },
      { path: '/relationships', element: <RelationshipsPage /> },
      { path: '/schema', element: <SchemaPage /> },
      { path: '/watch', element: <WatchPage /> },
      { path: '/schema/draft', element: <AdminOnly what="Trying a new schema" page={<DraftPage />} /> },
      { path: '/schema/preview', element: <AdminOnly what="Trying a new schema" page={<PreviewPage />} /> },
      { path: '/audit', element: <AdminOnly what="The audit log" page={<AuditPage />} /> },
      { path: '/keys', element: <AdminOnly what="Managing keys" page={<KeysPage />} /> },
      { path: '*', element: <PageNotFound /> },
    ],
  },
];
