import { expect, type Page, test } from '@playwright/test';
import { isPhone, open, seededSchema, write } from './console';

test.beforeAll(({ request }) => seededSchema(request));

const ask = (page: Page, subject: string, resource: string) =>
  open(page, `/check?${new URLSearchParams({ subject, permission: 'view', resource }).toString()}`);
const answer = (page: Page, title: string) => page.getByRole('heading', { level: 1, name: title });
const path = (page: Page) => page.getByRole('region', { name: 'Path' });

test('somebody is allowed, with the whole way', async ({ page }) => {
  await ask(page, 'user:mira', 'document:roadmap');
  await expect(answer(page, 'Allowed')).toBeVisible();
  await expect(page.getByText(/through 4 relationships/)).toBeVisible();
  for (const name of ['mira', 'eng', 'company', 'launch', 'roadmap']) {
    await expect(path(page).getByText(name, { exact: true }).first()).toBeVisible();
  }
  await page.getByRole('button', { name: 'Show details' }).click();
  await expect(page.getByText('group:eng#member@user:mira')).toBeVisible();
  const row = page.getByRole('row', { name: /user:ines/ });
  await expect(row).toContainText('Owner of launch, the parent folder');
});

test('a block denies', async ({ page }) => {
  await ask(page, 'user:teo', 'document:roadmap');
  await expect(answer(page, 'Denied')).toBeVisible();
  await expect(page.getByText(/^user:teo is blocked on document:roadmap\./)).toBeVisible();
  await expect(path(page).getByText('stops here')).toBeVisible();
});

test('no match denies and names what was looked at', async ({ page }) => {
  await ask(page, 'user:noor', 'document:roadmap');
  await expect(answer(page, 'Denied')).toBeVisible();
  await expect(path(page).getByText('no relationship')).toBeVisible();
  await page.getByRole('button', { name: 'Show details' }).click();
  await expect(page.getByText('folder:company#viewer', { exact: true })).toBeVisible();
});

test('a long way is folded and opens', async ({ page }) => {
  await ask(page, 'user:mira', 'document:floor-plan');
  await expect(path(page).getByText('11 folders')).toBeVisible();
  await path(page).getByRole('button', { name: 'Show them' }).click();
  await expect(path(page).getByText('stockholm')).toBeVisible();
  await path(page).getByRole('button', { name: 'Fold the middle' }).click();
  await expect(path(page).getByText('stockholm')).toBeHidden();
});

test('many subjects come in steps and can be filtered', async ({ page }) => {
  await ask(page, 'user:guest-07', 'document:pricing');
  await expect(page.getByText(/^First 8 shown/)).toBeVisible();
  await page.getByRole('button', { name: 'Show 8 more' }).click();
  await expect(page.getByText(/^First 16 shown/)).toBeVisible();
  await page.getByLabel('Filter').fill('guest-39');
  await expect(page.getByText(/^1 match/)).toBeVisible();
  await page.getByRole('button', { name: 'user:guest-39' }).click();
  await expect(page.getByText(/^user:guest-39 can view/)).toBeVisible();
});

test('a new question is asked with the form', async ({ page }) => {
  await open(page);
  await expect(answer(page, 'Allowed')).toBeVisible();
  if (isPhone(page)) await page.getByRole('button', { name: 'Change' }).click();
  await page.getByLabel('Can this subject').fill('user:arlo');
  await page.getByLabel('do this').selectOption('edit');
  await page.getByLabel('Consistency').selectOption({ label: 'Minimize latency' });
  await page.getByRole('button', { name: 'Check', exact: true }).click();
  await expect(page.getByText(/^user:arlo can edit document:roadmap/)).toBeVisible();
  await expect(page.getByText(/^Minimize latency/).last()).toBeVisible();
  await expect(page).toHaveURL(/subject=user%3Aarlo/);
});

test.describe('beyond the limits', () => {
  const groups = Array.from({ length: 30 }, (_, index) => `group:e2e-deep-${index}`);
  const chain = [
    `document:e2e-deep#viewer@${groups[0]}#member`,
    ...groups.slice(1).map((group, index) => `${groups[index]}#member@${group}#member`),
    `${groups.at(-1)}#member@user:mira`,
  ];
  test.beforeAll(({ request }) => write(request, 'TOUCH', ...chain));
  test.afterAll(({ request }) => write(request, 'DELETE', ...chain));

  test('there is an error and no decision', async ({ page }) => {
    await ask(page, 'user:mira', 'document:e2e-deep');
    await expect(answer(page, 'No answer')).toBeVisible();
    await expect(page.getByText(/an error, so nothing was allowed/)).toBeVisible();
    await expect(path(page).getByText('not known')).toBeVisible();
    await expect(page.getByText('Allowed', { exact: true })).toHaveCount(0);
    await expect(page.getByText('Denied', { exact: true })).toHaveCount(0);
  });
});

test('a type that does not exist gets no answer', async ({ page }) => {
  await ask(page, 'user:mira', 'planet:mars');
  await expect(answer(page, 'No answer')).toBeVisible();
  await expect(page.getByText(/no type planet/)).toBeVisible();
});

test('expand names everybody behind a permission', async ({ page }) => {
  await open(page, '/expand');
  const main = page.getByRole('main');
  await expect(main.getByText('Except', { exact: true })).toBeVisible();
  for (const name of ['arlo', 'kit', 'ines', 'juno', 'mira', 'teo']) {
    await expect(main.getByRole('link', { name: `Check user:${name}` }).first()).toBeVisible();
  }
  await main.getByRole('link', { name: 'Check user:ines' }).click();
  await expect(page.getByText(/^user:ines can view document:roadmap/)).toBeVisible();
});
