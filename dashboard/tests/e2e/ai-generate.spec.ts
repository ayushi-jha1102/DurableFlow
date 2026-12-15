import { expect, test } from '@playwright/test';

test('operator generates workflow from text and sees preview', async ({ page }) => {
  await page.goto('/login');
  await page.getByLabel('Username').fill(process.env.DURABLEFLOW_ADMIN_USER || 'admin');
  await page.getByLabel('Password').fill(process.env.DURABLEFLOW_ADMIN_PASSWORD || 'admin-pass-123');
  await page.getByRole('button', { name: 'Sign in' }).click();

  await expect(page.getByText('Workflow Executions')).toBeVisible();
  const createBtn = page.getByRole('button', { name: 'Create from text' });
  await expect(createBtn).toBeVisible();
  await createBtn.click();

  await page.getByLabel('Workflow description').fill('Reserve stock then charge payment');
  await page.getByRole('button', { name: 'Generate' }).click();
  await expect(page.getByRole('button', { name: 'Confirm and register' })).toBeVisible();
});
