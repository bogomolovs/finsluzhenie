const CACHE_NAME = 'finsluzhenie-cache-v2.4.0';

const STATIC_ASSETS = [
    '/manifest.json',
    '/favicon.png',
    '/offline.html'
];

// Установка Service Worker и предварительное кеширование офлайн-страницы и иконки
self.addEventListener('install', event => {
    event.waitUntil(
        caches.open(CACHE_NAME).then(cache => cache.addAll(STATIC_ASSETS))
    );
    self.skipWaiting();
});

// Очистка старых версий кеша при обновлении Service Worker
self.addEventListener('activate', event => {
    event.waitUntil(
        caches.keys().then(keys =>
            Promise.all(keys.filter(k => k !== CACHE_NAME).map(k => caches.delete(k)))
        )
    );
    self.clients.claim();
});

// Стратегия Network-First для страниц (всегда свежие данные с сервера, при потере сети — offline.html)
self.addEventListener('fetch', event => {
    if (event.request.method !== 'GET') {
        return;
    }

    if (event.request.mode === 'navigate') {
        event.respondWith(
            fetch(event.request).catch(() => caches.match('/offline.html'))
        );
        return;
    }

    event.respondWith(
        fetch(event.request).catch(() => caches.match(event.request))
    );
});
