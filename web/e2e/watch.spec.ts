import { expect, test } from '@playwright/test';
import { open, write } from './console';

const FIRST = 'document:e2e-watch#viewer@user:e2e-first';
const SECOND = 'document:e2e-watch#viewer@user:e2e-second';

test.beforeEach(({ request }) => write(request, 'DELETE', FIRST, SECOND));
test.afterAll(({ request }) => write(request, 'DELETE', FIRST, SECOND));

test('a write arrives, also one that was made during a pause', async ({ page, request }) => {
  await open(page, '/watch');
  await expect(page.getByText('Live', { exact: true })).toBeVisible();
  await write(request, 'TOUCH', FIRST);
  await expect(page.getByText(FIRST)).toBeVisible();

  await page.getByRole('button', { name: 'Pause' }).click();
  await expect(page.getByText('Paused', { exact: true })).toBeVisible();
  await write(request, 'TOUCH', SECOND);
  await page.getByRole('button', { name: 'Go on' }).click();
  await expect(page.getByText(SECOND)).toBeVisible();
  await expect(page.getByText(FIRST)).toHaveCount(1);
});

test('a lost connection is shown, and nothing is missed', async ({ page, request }) => {
  await open(page, '/watch');
  await expect(page.getByText('Live', { exact: true })).toBeVisible();
  await page.getByRole('button', { name: 'Pause' }).click();
  await page.route('**/v1/watch*', (route) => route.abort());
  await page.getByRole('button', { name: 'Go on' }).click();
  await expect(page.getByText('Connection lost', { exact: true })).toBeVisible();
  await write(request, 'TOUCH', FIRST);
  await page.unroute('**/v1/watch*');
  await expect(page.getByText(FIRST)).toBeVisible({ timeout: 20_000 });
  await expect(page.getByText('Live', { exact: true })).toBeVisible();
});
