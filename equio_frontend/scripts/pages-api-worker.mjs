const apiOrigin = __EQUIO_PAGES_API_ORIGIN__;
const apiPrefix = '/api/v1/';

export default {
  async fetch(request, env) {
    const url = new URL(request.url);
    if (!url.pathname.startsWith(apiPrefix)) return env.ASSETS.fetch(request);

    // Postal signs requests to Render directly; do not expose webhooks through Pages.
    if (url.pathname.startsWith(apiPrefix + 'webhooks/') || /%|\\/.test(url.pathname)) {
      return new Response(null, { status: 404, headers: { 'Cache-Control': 'no-store' } });
    }
    const target = new URL(apiOrigin);
    target.pathname = url.pathname;
    target.search = url.search;
    const headers = new Headers(request.headers);
    headers.delete('host');
    try {
      const response = await fetch(target, {
        method: request.method,
        headers,
        body: request.body,
        redirect: 'manual',
      });
      if (response.status >= 300 && response.status < 400) throw new Error('Unexpected API redirect');
      const outgoing = new Response(response.body, response);
      outgoing.headers.set('Cache-Control', 'no-store');
      return outgoing;
    } catch {
      return Response.json({ code: 'API_UNAVAILABLE' }, {
        status: 502,
        headers: { 'Cache-Control': 'no-store' },
      });
    }
  },
};
