import { expect, type Page, test } from '@playwright/test';
import { isAllowed, isPhone, open, otherSchema, putSchema, seededSchema } from './console';

test.beforeEach(({ request }) => seededSchema(request));
// The sample tenant should show the seeded schema to whoever looks at it next.
test.afterAll(({ request }) => seededSchema(request));

async function openPreview(page: Page) {
  await open(page, '/schema');
  await page.getByRole('button', { name: 'Try the prepared draft' }).click();
  await expect(
    page.getByRole('heading', { name: /^Version \d+ changes 4 of 24 sample checks$/ }),
  ).toBeVisible();
}

test('the prepared draft changes four results, and is activated', async ({ page, request }) => {
  const before = await seededSchema(request);
  expect(await isAllowed(request, 'user:kit', 'view', 'document:roadmap')).toBe(true);
  await openPreview(page);
  await expect(page.getByText('user:kit loses view on both documents')).toBeVisible();
  await expect(page.getByText('user:ines gains edit on both documents')).toBeVisible();
  if (isPhone(page)) await page.getByRole('button', { name: /^Show the 20 results/ }).click();
  else await expect(page.getByText(/^was /)).toHaveCount(4);

  await page.getByRole('button', { name: `Activate version ${before + 1}` }).click();
  const dialog = page.getByRole('dialog');
  await expect(dialog.getByRole('listitem')).toHaveCount(4);
  await dialog.getByRole('button', { name: `Activate version ${before + 1}` }).click();
  await expect(page.getByRole('heading', { name: `Version ${before + 1} is active` })).toBeVisible();

  // The text that was compared is the one in force, and not just any new version.
  expect(await isAllowed(request, 'user:kit', 'view', 'document:roadmap')).toBe(false);
  expect(await isAllowed(request, 'user:ines', 'edit', 'document:roadmap')).toBe(true);

  await page.getByRole('link', { name: 'Open audit log' }).click();
  await expect(page.getByRole('row', { name: /Schema activated/ }).first()).toContainText(
    `version ${before + 1}`,
  );
});

test('a version that somebody else activated is not replaced', async ({ page, request }) => {
  await openPreview(page);
  const faster = await putSchema(request, otherSchema);
  await page.getByRole('button', { name: /^Activate version/ }).click();
  const dialog = page.getByRole('dialog');
  await dialog.getByRole('button', { name: /^Activate version/ }).click();
  await expect(dialog.getByRole('alert')).toContainText('Not activated.');
  await dialog.getByRole('button', { name: 'Compare again' }).click();
  await expect(page.getByRole('button', { name: `Activate version ${faster + 1}` })).toBeVisible();
});

test('a draft that stored relationships do not fit cannot be activated', async ({ page }) => {
  await open(page, '/schema');
  await page.getByRole('button', { name: 'Draft a new version' }).click();
  await page.getByLabel('Schema', { exact: true }).fill('type user {}');
  await page.getByRole('button', { name: 'Preview the changes' }).click();
  await expect(page.getByRole('heading', { name: /does not fit the stored relationships/ })).toBeVisible();
  await expect(page.getByRole('button', { name: /^Activate/ })).toHaveCount(0);
});

test('a mistake in a draft is named with its line, and samples can be edited', async ({ page }) => {
  await openPreview(page);
  await page.getByRole('link', { name: 'Change the draft' }).click();
  const source = page.getByLabel('Schema', { exact: true });
  const good = await source.inputValue();
  await source.fill(good.replace('relation member: user', 'relation member: person'));
  await page.getByRole('button', { name: 'Preview the changes' }).click();
  await expect(page.getByRole('alert')).toContainText('Line 3');

  await source.fill(good);
  await page
    .getByLabel(/^Sample checks/)
    .fill('user:kit view document:roadmap\nuser:mira view folder:launch');
  await page.getByRole('button', { name: 'Preview the changes' }).click();
  await expect(page.getByRole('heading', { name: /changes 1 of 2 sample checks$/ })).toBeVisible();
});
