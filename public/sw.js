const CACHE_STATIC = 'gewinnbuddy-static-v1';
const CACHE_SHARE = 'gewinnbuddy-share-v1';

self.addEventListener('install', (event) => {
  event.waitUntil(self.skipWaiting());
});

self.addEventListener('activate', (event) => {
  event.waitUntil(
    caches.keys().then((keys) =>
      Promise.all(
        keys
          .filter((key) => key !== CACHE_STATIC && key !== CACHE_SHARE)
          .map((key) => caches.delete(key)),
      ),
    ).then(() => self.clients.claim()),
  );
});

self.addEventListener('fetch', (event) => {
  const url = new URL(event.request.url);

  if (event.request.method === 'POST' && url.pathname.endsWith('/share-target')) {
    event.respondWith(handleShareTarget(event.request));
    return;
  }

  if (event.request.method !== 'GET' || url.origin !== self.location.origin) {
    return;
  }

  event.respondWith(
    fetch(event.request)
      .then((networkResponse) => {
        if (networkResponse && networkResponse.status === 200) {
          const copy = networkResponse.clone();
          caches.open(CACHE_STATIC).then((cache) => cache.put(event.request, copy));
        }
        return networkResponse;
      })
      .catch(() => caches.match(event.request)),
  );
});

async function handleShareTarget(request) {
  try {
    const formData = await request.formData();
    const title = String(formData.get('title') || '');
    const text = String(formData.get('text') || '');
    const sharedUrl = String(formData.get('url') || '');
    const files = formData
      .getAll('images')
      .filter((item) => item && typeof item === 'object' && 'size' in item && item.size > 0);

    const cache = await caches.open(CACHE_SHARE);
    const existingKeys = await cache.keys();
    await Promise.all(existingKeys.map((req) => cache.delete(req)));

    await cache.put(
      './__shared_meta__',
      new Response(JSON.stringify({ title, text, url: sharedUrl, imageCount: files.length }), {
        headers: { 'Content-Type': 'application/json' },
      }),
    );

    await Promise.all(
      files.slice(0, 3).map((file, idx) =>
        cache.put(
          `./__shared_img_${idx}__`,
          new Response(file, {
            headers: { 'Content-Type': file.type || 'image/jpeg' },
          }),
        ),
      ),
    );
  } catch {
    // Ignore malformed share payloads and redirect cleanly
  }

  return Response.redirect('./?shared=1', 303);
}
