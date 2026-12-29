import { expect, test } from '@playwright/test';

test.use({ channel: process.env.EMAIL_E2E_CHANNEL || undefined });
test.skip(process.env.VITE_EMAIL_DRAFTS_ENABLED !== 'true', 'Email pilot UI flag is required');

for (const width of [390, 1280]) {
test(`completes a date-only draft and reviews a possible duplicate at ${width}px`, async ({ page }) => {
  await page.setViewportSize({ width, height: 900 });
  const id = '8e4df73e-0ac1-4457-81af-73b1b9695b38';
  const account = { id: 1, firstName: 'Eva', lastName: 'Test', language: 'es', currency: 'PEN',
    theme: 'light', timeFormat: '24', budgetMode: 'NORMAL', email: 'fixture@example.test', roles: ['USER'] };
  const draft = { id, version: 0, amount: 18.5, currency: 'PEN', occurredAt: null, operationDate: '2025-12-17',
    reviewReason: 'INCOMPLETE', description: null, categoryId: null, status: 'PENDING',
    originalAmount: null, originalCurrency: null, exchangeRate: null, originalTimeOffset: null };
  const refund = { ...draft, id: 'b0500ea4-0f0d-4767-b96e-c33432657fc1', reviewReason: 'REFUND',
    description: 'Tienda Uno', occurredAt: '2025-12-17T10:30:00' };
  const uncertain = { ...draft, id: '778724ad-2464-4976-ae6d-0a41b2c8e27e', amount: null,
    currency: null, dollarAmountHint: 5, description: 'ALDERCOURIERMAIL' };
  let approval: Record<string, unknown> | undefined;
  await page.route('**/api/v1/**', async route => {
    const req = route.request();
    const { pathname, searchParams } = new URL(req.url());
    const path = pathname.split('/api/v1')[1];
    const headers = { 'Access-Control-Allow-Origin': req.headers().origin ?? 'http://localhost:5178',
      'Access-Control-Allow-Credentials': 'true' };
    if (req.method() === 'OPTIONS') return route.fulfill({ status: 204, headers: {
      ...headers, 'Access-Control-Allow-Headers': req.headers()['access-control-request-headers'] ?? 'content-type',
      'Access-Control-Allow-Methods': 'GET,POST,PUT,OPTIONS',
    } });
    let json: unknown = [];
    if (path === '/auth/csrf') json = { token: 'fixture' };
    else if (path === '/auth/refresh') json = { ...account, accessToken: 'synthetic-fixture' };
    else if (path === '/profiles/me') json = account;
    else if (path === '/categories') json = [{ id: 8, name: 'Comida', color: '#164e63' }];
    else if (path === '/expense-drafts') json = approval ? [refund] : [refund, draft, uncertain];
    else if (path === '/expense-drafts/' + refund.id) json = { draft: refund, profileCurrency: 'PEN', matches: [] };
    else if (path === '/expense-drafts/review-count') json = { count: 0 };
    else if (path === '/expense-drafts/' + uncertain.id) json = { draft: uncertain, profileCurrency: 'PEN', matches: [],
      tentativeRelatedDraft: { id: '6f02cd1c-ec47-482e-9e31-d9603bf94189', description: 'Alder Courier',
        occurredAt: null, amount: 5, currency: 'USD', dollarAmountHint: null } };
    else if (path === '/expense-drafts/provenance') json = [21];
    else if (path === '/expense-drafts/' + id) json = { draft, profileCurrency: 'PEN',
      matches: searchParams.has('day') ? [{ id: 12, amount: 18.5, description: 'Almuerzo anterior', date: '2025-12-17T12:00' }] : [] };
    else if (path === '/expense-drafts/' + id + '/approve') {
      approval = req.postDataJSON() as Record<string, unknown>;
      json = { movementId: 21 };
    } else if (path === '/movements/page') {
      json = { items: approval ? [{ id: 21, amount: 18.5, type: 'EXPENSE', description: approval.description,
        categoryName: 'Comida', categoryId: 8, date: approval.date, source: 'MANUAL' }] : [], nextCursor: null };
    }
    return route.fulfill({ json, headers });
  });

  await page.goto('/history');
  await page.getByRole('button', { name: 'Borradores de correo' }).click();
  await page.getByRole('listitem').filter({ hasText: 'ALDERCOURIERMAIL' })
    .getByRole('button', { name: 'Revisar', exact: true }).click();
  await expect(page.getByText('Posible compra duplicada', { exact: true })).toBeVisible();
  await expect(page.getByText('5.00 con símbolo $, sin moneda confirmada', { exact: true })).toBeVisible();
  await expect(page.getByRole('combobox', { name: 'Moneda' })).toHaveValue('');
  await expect(page.getByRole('button', { name: 'Aprobar', exact: true })).toBeDisabled();
  await page.getByRole('button', { name: 'Volver', exact: true }).click();
  const adjustment = page.getByRole('listitem').filter({ hasText: 'Tienda Uno' });
  await expect(adjustment).toContainText('Devolución. No se puede registrar como gasto.');
  await adjustment.getByRole('button', { name: 'Revisar', exact: true }).click();
  await expect(page.getByLabel('Nombre del movimiento')).toHaveValue('Tienda Uno');
  await expect(page.getByRole('button', { name: 'Aprobar', exact: true })).toHaveCount(0);
  await page.getByRole('button', { name: 'Volver', exact: true }).click();
  await page.getByRole('listitem').filter({ hasText: 'Movimiento por correo' })
    .getByRole('button', { name: 'Revisar', exact: true }).click();
  await expect(page.getByRole('button', { name: 'Aprobar', exact: true })).toBeDisabled();
  await page.getByLabel('Nombre del movimiento').fill('Almuerzo editado');
  await page.getByLabel('Hora de operación').fill('14:30');
  await page.getByRole('combobox', { name: 'Categoría', exact: true }).selectOption('8');
  await page.getByLabel('Confirmo que corresponde a un gasto realizado.').check();
  await page.getByRole('button', { name: 'Aprobar', exact: true }).click();
  await expect(page.getByText('Almuerzo anterior', { exact: false })).toBeVisible();
  expect(approval).toBeUndefined();
  await page.getByLabel('Son movimientos distintos').check();
  await page.getByRole('button', { name: 'Aprobar', exact: true }).click();
  await expect(page.getByText('Gasto registrado en Historial.')).toBeVisible();
  expect(approval).toMatchObject({ description: 'Almuerzo editado', categoryId: 8, reviewedMatchIds: [12] });
  await expect(page.getByText('Almuerzo editado', { exact: true }).first()).toBeVisible();
});
}
