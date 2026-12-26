import { randomUUID } from 'node:crypto';
import { expect, test } from '@playwright/test';
import { isPhone, open } from './console';

test('a new key works with its role until it is revoked', async ({ page, browser }) => {
  const name = `End to end ${randomUUID().slice(0, 8)}`;
  await open(page, '/keys');
  await page.getByRole('button', { name: 'Create a key' }).click();
  const dialog = page.getByRole('dialog');
  await dialog.getByLabel('Name').fill(name);
  await dialog.getByRole('radio', { name: /^Reader/ }).check();
  await dialog.getByRole('button', { name: 'Continue' }).click();
  await dialog.getByRole('button', { name: 'Create key' }).click();
  const secret = await dialog.getByText(/^wl_/).innerText();
  await dialog.getByRole('button', { name: 'I have stored it' }).click();
  await expect(page.getByText(secret)).toHaveCount(0);

  const context = await browser.newContext({ viewport: page.viewportSize() });
  const reader = await context.newPage();
  await reader.goto(new URL('/relationships', page.url()).toString());
  await reader.getByLabel('API key').fill(secret);
  await reader.getByRole('button', { name: 'Open', exact: true }).click();
  await expect(reader.getByRole('row', { name: /group:eng/ }).first()).toBeVisible();
  await expect(reader.getByRole('button', { name: 'Add a relationship' })).toHaveCount(0);
  await expect(reader.getByRole('button', { name: /^Delete/ })).toHaveCount(0);
  if (isPhone(reader)) await reader.getByRole('button', { name: 'Menu' }).click();
  await expect(reader.getByRole('link', { name: 'Schema' })).toBeVisible();
  await expect(reader.getByRole('link', { name: 'Keys' })).toHaveCount(0);

  await page.getByRole('button', { name: `Revoke ${name}` }).click();
  await dialog.getByRole('button', { name: 'Revoke key' }).click();
  await expect(page.getByRole('row', { name })).toHaveCount(0);
  await reader.reload();
  await expect(reader.getByLabel('API key')).toBeVisible();
  await expect(reader.getByRole('alert')).toBeVisible();
  await context.close();
});

test('the last admin key cannot be revoked', async ({ page }) => {
  await open(page, '/keys');
  await page
    .getByRole('row', { name: /this console/ })
    .getByRole('button', { name: /^Revoke/ })
    .click();
  const dialog = page.getByRole('dialog');
  await dialog.getByRole('button', { name: 'Revoke key' }).click();
  await expect(dialog.getByRole('alert')).toContainText('Not revoked.');
});
