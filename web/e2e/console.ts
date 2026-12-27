import AxeBuilder from '@axe-core/playwright';
import { type APIRequestContext, expect, type Page } from '@playwright/test';

/** The schema that the sample data comes with. */
const SEEDED = `type user {}
type group {
  relation member: user | group#member
}
type folder {
  relation parent: folder
  relation owner: user
  relation viewer: user | group#member
  relation blocked: user | group#member
  permission view = viewer + owner + parent->view
  permission edit = (owner + parent->edit) - blocked
}
type document {
  relation parent: folder
  relation owner: user
  relation editor: user | group#member
  relation viewer: user | group#member
  relation blocked: user | group#member
  permission edit = (editor + owner) - blocked
  permission view = (viewer + editor + owner + parent->view) - blocked
}
`;

/** Opens the sample tenant the way a visitor does, and then a page of it. */
export async function open(page: Page, path = '/check') {
  await page.goto(path);
  await page.getByRole('button', { name: 'Open the sample tenant' }).click();
  await expect(page.getByText('Sample data', { exact: true })).toBeVisible();
}

/** Calls the service with the sample key, to prepare a test and to clean up after it. */
async function call(request: APIRequestContext, method: 'get' | 'post' | 'put', path: string, data?: object) {
  const { sampleKey } = (await (await request.get('/config.json')).json()) as { sampleKey: string };
  const answer = await request[method](path, {
    headers: { Authorization: `Bearer ${sampleKey}` },
    ...(data ? { data } : {}),
  });
  expect(answer.ok(), await answer.text()).toBe(true);
  return (await answer.json()) as unknown;
}

export const write = (
  request: APIRequestContext,
  operation: 'TOUCH' | 'DELETE',
  ...relationships: string[]
) =>
  call(request, 'post', '/v1/relationships/write', {
    changes: relationships.map((relationship) => ({ operation, relationship })),
  });

/** Puts a schema in force, whatever is in force now, and returns its version. */
export async function putSchema(request: APIRequestContext, source: string): Promise<number> {
  const { version } = (await call(request, 'put', '/v1/schema', { source })) as { version: number };
  return version;
}

/** Makes the seeded schema the one in force. Version numbers only grow, so no test may count on one. */
export async function seededSchema(request: APIRequestContext): Promise<number> {
  const now = (await call(request, 'get', '/v1/schema')) as { version: number; source: string };
  return now.source === SEEDED ? now.version : putSchema(request, SEEDED);
}

/** What the service itself says about a permission. */
export async function isAllowed(
  request: APIRequestContext,
  subject: string,
  permission: string,
  resource: string,
): Promise<boolean> {
  const { allowed } = (await call(request, 'post', '/v1/check', { subject, permission, resource })) as {
    allowed: boolean;
  };
  return allowed;
}

/** The same schema for the service, but another text and so another version. */
export const otherSchema = `// Somebody else was faster.\n${SEEDED}`;

export const isPhone = (page: Page) => (page.viewportSize()?.width ?? 0) < 900;

/** Opens a page from the navigation, which is behind a button on a phone. */
export async function goTo(page: Page, name: string) {
  if (isPhone(page)) await page.getByRole('button', { name: 'Menu' }).click();
  await page.getByRole('navigation').getByRole('link', { name, exact: true }).click();
  await expect(page).toHaveTitle(new RegExp(name === 'Check' ? '^Can ' : `^${name}`));
}

export async function expectAccessible(page: Page) {
  // The colours of a dialog are measured after it has faded in. An animation can also end by being cancelled.
  await page.evaluate(() =>
    Promise.allSettled(document.getAnimations().map((animation) => animation.finished)),
  );
  const { violations } = await new AxeBuilder({ page }).analyze();
  expect(violations.map(({ id, nodes }) => `${id}: ${nodes.map((node) => node.html).join('\n')}`)).toEqual(
    [],
  );
}

export async function expectNoSidewaysScroll(page: Page) {
  expect(
    await page.evaluate(() => document.documentElement.scrollWidth - document.documentElement.clientWidth),
  ).toBeLessThanOrEqual(0);
}
