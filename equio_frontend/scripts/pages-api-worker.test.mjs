import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';
import test from 'node:test';

const upstream = 'https://example.test';
const source = (await readFile(new URL('./pages-api-worker.mjs', import.meta.url), 'utf8'))
  .replace('__EQUIO_PAGES_API_ORIGIN__', JSON.stringify(upstream));
const { default: worker } = await import('data:text/javascript,' + encodeURIComponent(source));
const origin = 'https://equio-staging.pages.dev';
const env = { ASSETS: { fetch: request => new Response(new URL(request.url).pathname) } };

test('delegates SPA assets and blocks the webhook route', async () => {
  const route = await worker.fetch(new Request(origin + '/login'), env);
  assert.equal(await route.text(), '/login');
  const webhook = await worker.fetch(new Request(origin + '/api/v1/webhooks/postal'), env);
  assert.equal(webhook.status, 404);
});

test('preserves auth headers, request body and multiple Set-Cookie headers', async t => {
  t.mock.method(globalThis, 'fetch', async (url, init) => {
    assert.equal(url.href, upstream + '/api/v1/auth/sign-in');
    assert.equal(init.redirect, 'manual');
    assert.equal(init.headers.get('cookie'), 'XSRF-TOKEN=test');
    assert.equal(init.headers.get('x-xsrf-token'), 'test');
    assert.equal(await new Response(init.body).text(), '{}');
    return new Response('{}', { headers: [
      ['Set-Cookie', 'a=1; Path=/; Secure; SameSite=Strict'],
      ['Set-Cookie', 'b=2; Path=/; Secure; HttpOnly; SameSite=Strict'],
    ] });
  });
  const response = await worker.fetch(new Request(origin + '/api/v1/auth/sign-in', {
    method: 'POST', body: '{}', headers: { 'Cookie': 'XSRF-TOKEN=test', 'X-XSRF-TOKEN': 'test' },
  }), env);
  assert.equal(response.status, 200);
  assert.equal(response.headers.getSetCookie().length, 2);
  assert.match(response.headers.get('set-cookie'), /HttpOnly/);
  assert.equal(response.headers.get('cache-control'), 'no-store');
});

test('does not follow upstream redirects or disclose their location', async t => {
  t.mock.method(globalThis, 'fetch', async () => Response.redirect('https://elsewhere.test', 307));
  const response = await worker.fetch(new Request(origin + '/api/v1/auth/csrf'), env);
  assert.equal(response.status, 502);
  assert.equal(response.headers.get('location'), null);
});
