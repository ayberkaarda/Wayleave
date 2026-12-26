import { expect, test } from '@playwright/test';
import { goTo, isPhone, open } from './console';

test('a wrong key is refused, and the sample tenant opens', async ({ page }) => {
  await page.goto('/');
  await page.getByLabel('API key').fill('wl_not-a-key');
  await page.getByRole('button', { name: 'Open', exact: true }).click();
  await expect(page.getByRole('alert')).toContainText('does not accept this key');
  await page.getByRole('button', { name: 'Open the sample tenant' }).click();
  await expect(page.getByText('Sample data')).toBeVisible();
  await expect(page.getByRole('heading', { name: 'Allowed' })).toBeVisible();
});

test('a key stays for a reload, and is gone after signing out', async ({ page }) => {
  await open(page, '/relationships');
  await page.reload();
  await expect(page.getByRole('heading', { name: 'Relationships' })).toBeVisible();
  if (isPhone(page)) await page.getByRole('button', { name: 'Menu' }).click();
  await page.getByRole('button', { name: 'Sign out' }).click();
  await expect(page.getByLabel('API key')).toBeVisible();
  await page.reload();
  await expect(page.getByLabel('API key')).toBeVisible();
});

test('the navigation leads to every screen', async ({ page }) => {
  await open(page);
  for (const [name, heading] of [
    ['Expand', 'Expand'],
    ['Relationships', 'Relationships'],
    ['Schema', /^Version \d+ is in force$/],
    ['Watch', 'Watch'],
    ['Audit log', 'Audit log'],
    ['Keys', 'Keys'],
    ['Check', 'Allowed'],
  ] as const) {
    await goTo(page, name);
    await expect(page.getByRole('heading', { level: 1, name: heading })).toBeVisible();
  }
});
