import { test, expect } from '@playwright/test';

for (const width of [390, 1440]) {
  test(`checks a purchase without recording it at ${width}px`, async ({ page }) => {
    await page.setViewportSize({ width, height: 900 });
    const account = { id: 1, firstName: 'Eva', lastName: 'Test', language: 'es', currency: 'PEN',
      theme: 'light', timeFormat: '24', budgetMode: 'NORMAL', email: 'fixture@example.test', roles: ['USER'] };
    const writes: string[] = [];
    await page.route('**/api/v1/**', async route => {
      const req = route.request();
      const path = new URL(req.url()).pathname.split('/api/v1')[1];
      const headers = { 'Access-Control-Allow-Origin': req.headers().origin ?? 'http://localhost:5178',
        'Access-Control-Allow-Credentials': 'true' };
      if (req.method() === 'OPTIONS') return route.fulfill({ status: 204, headers: {
        ...headers, 'Access-Control-Allow-Headers': req.headers()['access-control-request-headers'] ?? 'content-type',
        'Access-Control-Allow-Methods': 'GET,POST,PUT,OPTIONS',
      } });
      if (req.method() !== 'GET' && !path.startsWith('/auth/')) writes.push(path);
      let json: unknown = [];
      if (path === '/auth/csrf') json = { token: 'fixture' };
      else if (path === '/auth/refresh') json = { ...account, accessToken: 'synthetic-fixture' };
      else if (path === '/profiles/me') json = account;
      else if (path === '/budgets') json = [
        { id: 1, name: 'Mensual', status: 'ACTIVE', scope: 'GLOBAL', parentBudgetId: null,
          totalAmount: 1000, assignableAmount: 900, spentAmount: 480, remainingAmount: 420 },
        { id: 2, name: 'Ocio', categoryName: 'Ocio', categoryId: 2, status: 'ACTIVE', scope: 'LINKED_CATEGORY',
          parentBudgetId: 1, totalAmount: 200, assignableAmount: null, spentAmount: 130, remainingAmount: 70 },
      ];
      else if (path === '/dashboard/summary') json = { balance: 560, startDate: '2020-01-01', endDate: '2099-12-31' };
      else if (path === '/categories') json = [{ id: 2, name: 'Ocio', color: '#164e63' }];
      return route.fulfill({ json, headers });
    });
    await page.goto('/me-alcanza');
    await expect(page.getByRole('heading', { name: '¿Me alcanza?' })).toBeVisible();
    const source = page.getByLabel('Saldo de referencia');
    await source.selectOption('2');
    const result = page.getByRole('status');
    await expect(result).toContainText('70.00');
    await page.getByLabel('Precio del gasto').fill('120');
    await expect(result).toContainText('Superas el saldo elegido');
    await expect(result).toContainText('50.00');
    await page.screenshot({ path: test.info().outputPath('quick.png'), fullPage: true });
    await page.getByRole('button', { name: /Probar .*70/ }).click();
    await expect(result).toContainText('Te alcanza justo');
    await page.getByRole('button', { name: 'Comprobar también mi dinero' }).click();
    await page.getByLabel('Disponible hoy').fill('620');
    await page.getByRole('button', { name: 'Reserva, pagos e ingresos' }).click();
    await page.getByLabel('Reserva a proteger').fill('100');
    await page.getByRole('button', { name: 'Pago pendiente' }).click();
    await page.getByLabel('Importe', { exact: true }).fill('500');
    await expect(result).toContainText('No cubres todos tus compromisos');
    await expect(result).toContainText('50.00');
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
    await page.screenshot({ path: test.info().outputPath('affordability.png'), fullPage: true });
    await source.selectOption('month');
    await expect(result).toContainText('490.00');
    await page.getByRole('button', { name: 'Registrar gasto' }).click();
    await expect(page.getByRole('spinbutton')).toHaveValue('70');
    expect(writes).toEqual([]);
  });
}
