import { test } from 'node:test';
import assert from 'node:assert/strict';
import { fixture, main, score } from './compare-models.mjs';

const data = fixture(1);
const id = note => data.items.find(item => item.note === note).id;
const pair = (a, b) => ({ a: id(a), b: id(b), reason: 'variant' });

test('seeds change order, not reference labels or note inventory', () => {
  const next = fixture(2);
  assert.deepEqual(fixture(1), data);
  assert.notDeepEqual(data.items, next.items);
  assert.deepEqual(data.labels, next.labels);
  const notes = d => d.items.map(i => i.note).sort();
  assert.deepEqual(notes(data), notes(next));
  assert.ok(data.items.every(item => Object.keys(item).join() === 'id,note'));
});

test('no proposals is not perfect precision', () => {
  const r = score(data, { pairs: [] });
  assert.equal(r.precisionLabeled, null);
  assert.equal(r.recall, 0);
  assert.equal(r.missed.length, 10);
  assert.equal(r.controlsPassed, 13);
});

test('orientation does not affect scoring, unreviewed pairs stay visible', () => {
  const r = score(data, { pairs: [
    pair('estacionamiento', 'cochera'), pair('pan de queso', 'pan queso'),
    pair('snack', 'galleta'), pair('espresso', 'peaje'),
  ] });
  assert.equal(r.recall, 0.1);
  assert.equal(r.precisionLabeled, 0.5);
  assert.equal(r.controlsPassed, 12);
  assert.equal(r.wrong.length, 1);
  assert.equal(r.unknown.length, 1);
  assert.equal(r.ambiguous.length, 1);
  assert.equal(r.requiresReview, true);
});

test('rejects fabricated, overlapping or malformed pairs and extra fields', () => {
  const valid = pair('espresso', 'espreso');
  for (const invalid of [
    null, { pairs: [], score: 1 }, { pairs: [valid, valid] },
    { pairs: [{ ...valid, b: valid.a }] }, { pairs: [{ ...valid, a: 1000 }] },
    { pairs: [{ ...valid, a: '1' }] }, { pairs: [{ ...valid, price: 2 }] },
    { pairs: [{ ...valid, reason: 'invented' }] },
  ]) assert.throws(() => score(data, invalid));
});

test('dry run is offline; each explicit adapter sends only notes once and accounts for usage', async t => {
  const output = JSON.stringify({ pairs: [] });
  const usage = { input_tokens: 4000, output_tokens: 500 };
  const original = process.env;
  process.env = { ANTHROPIC_API_KEY: 'unused', OPENAI_API_KEY: 'unused',
    GOOGLE_CLOUD_PROJECT: 'dummy-project', GOOGLE_CLOUD_ACCESS_TOKEN: 'unused' };
  t.after(() => { process.env = original; });
  const sender = t.mock.method(globalThis, 'fetch', async (url, request) => {
    const body = JSON.parse(request.body);
    const input = body.input ?? body.messages?.[0].content ?? body.contents?.[0].parts[0].text;
    assert.deepEqual(JSON.parse(input), data.items);
    assert.equal(request.redirect, 'error');
    switch (new URL(url).hostname) {
      case 'api.anthropic.com':
        return Response.json({ usage, stop_reason: 'end_turn', content: [{ type: 'text', text: output }] });
      case 'api.openai.com':
        assert.equal(body.store, false);
        return Response.json({ usage, status: 'completed',
          output: [{ content: [{ type: 'output_text', text: output }] }] });
      case 'aiplatform.googleapis.com':
        return Response.json({ usageMetadata: { promptTokenCount: 4000, totalTokenCount: 4500 },
          candidates: [{ finishReason: 'STOP', content: { parts: [{ text: output }] } }] });
      default: assert.fail('Unexpected endpoint');
    }
  });
  const dry = await main([]);
  await assert.rejects(main(['--run', 'unlisted']));
  assert.equal(sender.mock.callCount(), 0);
  const prices = [0.00065, 0.00065, 0.0004, 0.00175, 0.00245];
  for (const [i, model] of dry.models.entries()) {
    const report = await main(['--run', model]);
    assert.equal(report.estimatedUsd, prices[i]);
    assert.equal(report.recall, 0);
  }
  assert.equal(sender.mock.callCount(), 5);
  sender.mock.mockImplementation(async () => Response.json({ status: 'incomplete', output: [] }));
  const invalid = await main(['--run', 'gpt-6-luna']);
  assert.equal(invalid.invalid, true);
  assert.equal(invalid.estimatedUsd, null);
  assert.equal(invalid.recall, undefined);
});
