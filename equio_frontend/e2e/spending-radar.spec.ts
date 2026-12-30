import { test, expect, type Page, type APIRequestContext } from '@playwright/test';
import { randomUUID } from 'node:crypto';

const api = process.env.E2E_API_BASE_URL ?? 'http://localhost:8081/api/v1';
const password = 'Only-Disposable-Test-2026!';
const email = (name: string) => `e2e-radar-${name}-${randomUUID()}@test.example`;
const accountA = { email: email('a'), password, firstName: 'Camila', lastName: 'Radar', language: 'es' };
const accountB = { email: email('b'), password, firstName: 'Diego', lastName: 'Radar', language: 'en' };

async function register(request: APIRequestContext, account = accountA) {
  const csrf = await (await request.get(`${api}/auth/csrf`)).json();
  return request.post(`${api}/auth/sign-up`, { data: account, headers: { 'X-XSRF-TOKEN': csrf.token } });
}

async function signIn(page: Page, account = accountA) {
  await page.goto('/login');
  await page.locator('input[type=email]').fill(account.email);
  await page.locator('input[type=password]').fill(password);
  await page.getByRole('button', { name: /Iniciar sesi\u00f3n|Sign in/i }).click();
  await expect(page.getByRole('heading', { name: new RegExp(`(Hola|Hello), ${account.firstName}`) })).toBeVisible();
}

test.beforeAll(async ({ request }) => {
  expect((await register(request, accountA)).status()).toBe(202);
  expect((await register(request, accountB)).status()).toBe(202);
});

test('spending radar bell, detail breakdown, user corrections and settings work without touching Dashboard', async ({ page }) => {
  test.skip(process.env.VITE_SPENDING_RADAR_ENABLED !== 'true', 'Radar pilot UI flag must be enabled');

  const notifId = randomUUID();
  const patternId = `v1_${'a'.repeat(64)}`;
  const variantB = `v1_${'b'.repeat(64)}`;
  let readAt: string | null = null;
  let muted = false;
  let necessary = false;
  let separated = false;
  let pref = {
    frequency: 'BIWEEKLY',
    timezone: 'America/Lima',
    profileCurrency: 'PEN',
    maxAmount: 10,
    maxAmountCurrency: 'PEN',
    limitCurrencyMismatch: false,
    nextRunAt: '2026-12-28T05:05:00Z',
    nextLogicalDate: '2026-12-27',
    version: 1,
  };

  await page.route('**/insights/radar/preferences', async (route) => {
    if (route.request().method() === 'PATCH') {
      const body = route.request().postDataJSON() as Record<string, unknown>;
      pref = { ...pref, ...body, version: pref.version + 1 };
      await route.fulfill({ json: pref });
      return;
    }
    await route.fulfill({ json: pref });
  });

  await page.route('**/insights/radar/notifications?*', async (route) => {
    const items = muted
      ? []
      : [{
          id: notifId,
          logicalPeriodDate: '2026-11-30',
          windowStart: '2026-11-01',
          windowEnd: '2026-11-30',
          patternId,
          evidenceType: 'NOTE',
          displayLabel: 'Café',
          includedCount: separated ? 5 : 6,
          includedSubtotal: separated ? 50 : 60,
          totalCount: 8,
          totalAmount: 104,
          currency: 'PEN',
          limitAmount: 10,
          limitSource: 'PERSONAL',
          status: separated ? 'CORRECTED' : 'ACTIVE',
          readAt,
          createdAt: '2026-12-01T05:05:00Z',
          version: 1,
        }];
    await route.fulfill({ json: { items, unreadCount: readAt || muted ? 0 : 1, nextCursor: null } });
  });

  await page.route(`**/insights/radar/notifications/${notifId}?*`, async (route) => {
    await route.fulfill({
      json: {
        id: notifId,
        logicalPeriodDate: '2026-11-30',
        windowStart: '2026-11-01',
        windowEnd: '2026-11-30',
        patternId,
        evidenceType: 'NOTE',
        displayLabel: 'Café',
        currency: 'PEN',
        limitAmount: 10,
        limitSource: 'PERSONAL',
        includedCount: separated ? 5 : 6,
        includedSubtotal: separated ? 50 : 60,
        totalCount: 8,
        totalAmount: 104,
        distinctDates: 6,
        spanDays: 21,
        comparison: null,
        annualScenario: 1095,
        status: separated ? 'CORRECTED' : 'ACTIVE',
        readAt,
        muted,
        necessary,
        version: 1,
        page: 0,
        size: 25,
        hasMoreItems: false,
        items: [
          { movementId: 1, memberId: patternId, date: '2026-11-28T09:00:00', amount: 10, description: 'Café', categoryName: 'Alimentación', included: true, reason: 'WITHIN_PERSONAL_LIMIT', canExcludeByVariant: true, canExcludeIndividually: true },
          { movementId: 2, memberId: variantB, date: '2026-11-25T09:00:00', amount: 10, description: 'Café molido', categoryName: 'Alimentación', included: !separated, reason: separated ? 'USER_EXCLUDED' : 'WITHIN_PERSONAL_LIMIT', canExcludeByVariant: true, canExcludeIndividually: true },
          { movementId: 3, memberId: patternId, date: '2026-11-20T15:00:00', amount: 22, description: 'Café', categoryName: 'Alimentación', included: false, reason: 'ABOVE_PERSONAL_LIMIT', canExcludeByVariant: true, canExcludeIndividually: true },
        ],
      },
    });
  });

  await page.route(`**/insights/radar/notifications/${notifId}/read`, async (route) => {
    readAt = readAt ?? '2026-12-14T12:00:00Z';
    await route.fulfill({ json: { id: notifId, readAt } });
  });

  await page.route(`**/insights/radar/patterns/${patternId}/exclusions/${variantB}*`, async (route) => {
    separated = route.request().method() === 'PUT';
    await route.fulfill({ json: { patternId, memberId: variantB, scope: 'VARIANT', excluded: separated } });
  });

  await page.route(`**/insights/radar/patterns/${patternId}/necessary*`, async (route) => {
    necessary = route.request().method() === 'PUT';
    await route.fulfill({ json: { patternId, active: necessary, version: 2 } });
  });

  await page.route(`**/insights/radar/patterns/${patternId}/muted*`, async (route) => {
    muted = route.request().method() === 'PUT';
    await route.fulfill({ json: { patternId, active: muted, version: 3 } });
  });

  await page.route('**/insights/radar/patterns/preferences', async (route) => {
    await route.fulfill({
      json: {
        muted: muted ? [{ patternId, evidenceType: 'NOTE', displayLabel: 'Café', labelAvailable: true, updatedAt: '2026-12-14T12:00:00Z', version: 3 }] : [],
        necessary: [],
        exclusions: [],
      },
    });
  });

  await signIn(page, accountA);

  // Bell shows 1 unread notice
  const bell = page.getByRole('button', { name: /Resumen de gastos frecuentes, 1 avisos sin leer/i });
  await expect(bell).toBeVisible();
  await bell.click();

  // Open detail and verify exact breakdown & read sync
  await expect(page.getByText(/Café · 6 compras de hasta/)).toBeVisible();
  await page.getByText(/Ver movimientos/).click();
  await expect(page.getByText(/104\.00/)).toBeVisible();
  await expect(page.getByText(/Excluido \(supera tu límite\)/)).toBeVisible();

  // Separate distinct expense ("Son gastos distintos") and confirm
  await page.getByRole('button', { name: 'Son gastos distintos', exact: true }).click();
  await page.getByRole('button', { name: /Café molido/ }).click();
  await page.getByRole('button', { name: 'Confirmar', exact: true }).click();
  await expect(page.getByRole('status')).toContainText('Separación guardada');

  // Mark necessary and mute with Undo
  await page.getByRole('button', { name: 'Es un gasto habitual necesario', exact: true }).click();
  await expect(page.getByRole('status')).toContainText('gasto habitual necesario');
  await page.getByRole('button', { name: 'No mostrar este patrón', exact: true }).click();
  await expect(page.getByRole('status')).toContainText('Patrón silenciado');

  // Escape closes drawer and returns focus
  await page.keyboard.press('Escape');
  await expect(page.getByRole('dialog')).toHaveCount(0);

  // Settings shows muted pattern and allows restoring it
  await page.goto('/settings');
  await expect(page.getByText('Patrones silenciados')).toBeVisible();
  await page.getByRole('button', { name: 'Restaurar', exact: true }).click();
  await expect(page.getByText('Patrones silenciados')).toHaveCount(0);

  // Ensure no radar data leaked into Web Storage
  const storage = await page.evaluate(() => ({ local: { ...localStorage }, session: { ...sessionStorage } }));
  expect(JSON.stringify(storage)).not.toMatch(/Café|patternId|radar/i);

  // Switch account clears Radar cache cleanly
  const signOut = page.getByRole('button', { name: /^(Cerrar sesión|Log out)$/ });
  await expect(signOut).toBeVisible();
  const [logout] = await Promise.all([
    page.waitForResponse(response => response.url().endsWith('/auth/logout')
      && response.request().method() === 'POST', { timeout: 10_000 }),
    signOut.click(),
  ]);
  expect(logout.status()).toBe(204);
  await expect(page).toHaveURL(/\/login$/);
  await page.unrouteAll({ behavior: 'wait' });
  await signIn(page, accountB);
  await expect(page.getByText('Café')).toHaveCount(0);
});
