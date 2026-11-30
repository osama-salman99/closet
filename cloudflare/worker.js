// closet-ai: lets the Closet app (and nobody else) make pictures with Cloudflare's own image models.
// The app sends a multipart form (prompt, width, height, seed, input_image_0..N) and gets JPEG bytes back.
// The Cloudflare account's API token cannot call the models directly, so this small Worker does it.
const ALLOWED = ['flux-2-klein-4b', 'flux-2-klein-9b'];

export default {
  async fetch(req, env) {
    if (req.method !== 'POST' || req.headers.get('x-closet-token') !== env.TOKEN) {
      return new Response('forbidden', { status: 403 });
    }
    const model = new URL(req.url).searchParams.get('model') || ALLOWED[0];
    if (!ALLOWED.includes(model)) return new Response('unknown model', { status: 400 });
    try {
      const out = await env.AI.run('@cf/black-forest-labs/' + model, {
        multipart: { body: req.body, contentType: req.headers.get('content-type') },
      });
      const bytes = Uint8Array.from(atob(out.image), (c) => c.charCodeAt(0));
      return new Response(bytes, { headers: { 'content-type': 'image/jpeg' } });
    } catch (e) {
      const text = String((e && e.message) || e);
      // 4006 = the account's free daily allowance is used up; the app shows "back tomorrow" for it.
      const spent = /4006|daily free allocation|neurons/i.test(text);
      return new Response(text.slice(0, 500), { status: spent ? 429 : 502 });
    }
  },
};
