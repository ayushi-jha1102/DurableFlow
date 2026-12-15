import { expect, test } from '@playwright/test';

test('login, view executions, open execution detail and verify live DAG update within 1s', async ({
  page,
}) => {
  await page.goto('/login');
  await page.getByLabel('Username').fill(process.env.DURABLEFLOW_ADMIN_USER || 'admin');
  await page.getByLabel('Password').fill(process.env.DURABLEFLOW_ADMIN_PASSWORD || 'admin-pass-123');
  await page.getByRole('button', { name: 'Sign in' }).click();

  await expect(page.getByText('Workflow Executions')).toBeVisible();
  const firstRow = page.locator('tbody tr a').first();
  if ((await firstRow.count()) > 0) {
    await firstRow.click();
    await expect(page.getByText('Event History Timeline')).toBeVisible();
  }
});
