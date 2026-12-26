import { expect, type Page, test } from '@playwright/test';
import { expectAccessible, expectNoSidewaysScroll, isPhone, open, seededSchema } from './console';

test.beforeAll(({ request }) => seededSchema(request));

const check = (subject: string, resource: string) =>
  `/check?${new URLSearchParams({ subject, permission: 'view', resource }).toString()}`;
const h1 = (page: Page, name: string | RegExp) =>
  expect(page.getByRole('heading', { level: 1, name })).toBeVisible();

/** Every screen with the sample data, each with something that shows that it has loaded. */
const screens: [name: string, visit: (page: Page) => Promise<void>][] = [
  [
    'sign in',
    async (page) => {
      await page.goto('/');
      await h1(page, 'Open the console');
    },
  ],
  ...(
    [
      ['allowed', check('user:mira', 'document:roadmap'), 'Allowed'],
      ['denied', check('user:teo', 'document:roadmap'), 'Denied'],
      ['no match', check('user:noor', 'document:roadmap'), 'Denied'],
      ['long way', check('user:mira', 'document:floor-plan'), 'Allowed'],
      ['no answer', check('user:mira', 'planet:mars'), 'No answer'],
      ['expand', '/expand', 'Expand'],
      ['relationships', '/relationships', 'Relationships'],
      ['schema', '/schema', /is in force/],
      ['draft', '/schema/draft', /^Draft of version/],
      ['watch', '/watch', 'Watch'],
      ['audit log', '/audit', 'Audit log'],
      ['keys', '/keys', 'Keys'],
      ['missing page', '/nothing', 'There is no such page'],
    ] as const
  ).map(([name, path, heading]): [string, (page: Page) => Promise<void>] => [
    name,
    async (page) => {
      await open(page, path);
      await h1(page, heading);
    },
  ]),
  [
    'preview',
    async (page) => {
      await open(page, '/schema');
      await page.getByRole('button', { name: 'Try the prepared draft' }).click();
      await h1(page, /changes 4 of 24/);
    },
  ],
];

for (const [name, visit] of screens) {
  test(`${name}: accessible, and nothing scrolls sideways`, async ({ page }) => {
    await visit(page);
    await expect(page.locator('main [aria-busy=true]')).toHaveCount(0);
    await expectAccessible(page);
    await expectNoSidewaysScroll(page);
  });
}

test('the dialogs are accessible', async ({ page }) => {
  await open(page, '/relationships');
  await page.getByRole('button', { name: 'Add a relationship' }).click();
  await page.getByRole('button', { name: 'Continue' }).click();
  await expectAccessible(page);
  await page.keyboard.press('Escape');
  await page
    .getByRole('button', { name: /^Delete/ })
    .first()
    .click();
  await expectAccessible(page);
  await page.keyboard.press('Escape');
  await expect(page.getByRole('dialog')).toHaveCount(0);

  await page.goto('/keys');
  await page.getByRole('button', { name: 'Create a key' }).click();
  await expectAccessible(page);
});

test('a phone shows the question in one line and the whole navigation behind a button', async ({ page }) => {
  test.skip(!isPhone(page), 'Only on a phone');
  await open(page);
  await expect(page.getByLabel('Can this subject')).toBeHidden();
  await page.getByRole('button', { name: 'Change' }).click();
  await expect(page.getByLabel('Can this subject')).toBeVisible();
  await page.getByRole('button', { name: 'Menu' }).click();
  await expect(page.getByRole('navigation').getByRole('link')).toHaveCount(7);
  await expectAccessible(page);
});

test('nothing moves while a page loads', async ({ page }) => {
  await page.addInitScript(() => {
    const seen = window as unknown as { moved: number };
    seen.moved = 0;
    new PerformanceObserver((list) => {
      for (const entry of list.getEntries() as (PerformanceEntry & {
        value: number;
        hadRecentInput: boolean;
      })[]) {
        if (!entry.hadRecentInput) seen.moved += entry.value;
      }
    }).observe({ type: 'layout-shift', buffered: true });
  });
  await open(page);
  for (const path of ['/check', '/expand', '/relationships', '/schema', '/audit', '/keys']) {
    await page.goto(path);
    await expect(page.locator('main [aria-busy=true]')).toHaveCount(0);
    await page.waitForLoadState('networkidle');
    const moved = await page.evaluate(() => (window as unknown as { moved: number }).moved);
    expect(moved, path).toBeLessThan(0.02);
  }
});
