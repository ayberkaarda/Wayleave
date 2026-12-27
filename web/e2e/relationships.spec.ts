import { expect, test } from '@playwright/test';
import { goTo, open, write } from './console';

const RELATIONSHIP = 'document:e2e-notes#viewer@user:e2e-reader';

test.beforeEach(({ request }) => write(request, 'DELETE', RELATIONSHIP));
test.afterEach(({ request }) => write(request, 'DELETE', RELATIONSHIP));

test('a relationship is added, seen in the audit log and deleted', async ({ page }) => {
  await open(page, '/relationships');
  await page.getByRole('button', { name: 'Add a relationship' }).click();
  const dialog = page.getByRole('dialog');
  await dialog.getByLabel('Resource').fill('document:e2e-notes');
  await dialog.getByLabel('Relation').selectOption('viewer');
  await dialog.getByLabel('Subject').fill('user:e2e-reader');
  await dialog.getByLabel('Ends at').fill('2099-01-05T08:00');
  await dialog.getByRole('button', { name: 'Continue' }).click();
  await expect(dialog.getByText(RELATIONSHIP)).toBeVisible();
  await dialog.getByRole('button', { name: 'Add relationship' }).click();
  await expect(dialog).toBeHidden();

  await page.getByLabel('Resource ID').fill('e2e-notes');
  await page.keyboard.press('Enter');
  const row = page.getByRole('row', { name: /document:e2e-notes/ });
  await expect(row).toContainText('5 Jan 2099');

  await goTo(page, 'Audit log');
  await page.getByRole('textbox', { name: 'Resource', exact: true }).fill('document:e2e-notes');
  await page.keyboard.press('Enter');
  await expect(page.getByRole('row', { name: /Relationship added/ }).first()).toContainText(RELATIONSHIP);

  await goTo(page, 'Relationships');
  await page.getByLabel('Resource ID').fill('e2e-notes');
  await page.keyboard.press('Enter');
  await page.getByRole('button', { name: /^Delete document:e2e-notes/ }).click();
  await dialog.getByRole('button', { name: 'Delete relationship' }).click();
  await expect(page.getByText(/^No relationship matches/)).toBeVisible();
});

test('what does not fit the schema is refused', async ({ page }) => {
  await open(page, '/relationships');
  await page.getByRole('button', { name: 'Add a relationship' }).click();
  const dialog = page.getByRole('dialog');
  await dialog.getByLabel('Resource').fill('document:e2e-notes');
  await dialog.getByLabel('Relation').selectOption('parent');
  await dialog.getByLabel('Subject').fill('user:e2e-reader');
  await dialog.getByRole('button', { name: 'Continue' }).click();
  await dialog.getByRole('button', { name: 'Add relationship' }).click();
  await expect(dialog.getByRole('alert')).toBeVisible();
  await dialog.getByRole('button', { name: 'Back' }).click();
  await expect(dialog.getByLabel('Subject')).toHaveValue('user:e2e-reader');
});

test('the list comes in pages', async ({ page }) => {
  await open(page, '/relationships');
  await expect(page.getByText('First 50 shown')).toBeVisible();
  await page.getByRole('button', { name: 'Show 50 more' }).click();
  await expect(page.getByText(/^(First 100 shown|\d+ relationships)$/)).toBeVisible();
  await page.getByRole('combobox', { name: 'Relation', exact: true }).selectOption('blocked');
  await expect(page.getByRole('row', { name: /document:roadmap/ })).toContainText('user:teo');
  await expect(page.getByRole('row', { name: /group:eng/ })).toHaveCount(0);
});
