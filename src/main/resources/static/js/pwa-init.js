/**
 * Скрипт инициализации Progressive Web App (PWA) («ФинСлужение»).
 * <p>
 * Регистрирует фоновый Service Worker ({@code /sw.js}) после полной загрузки страницы
 * для поддержки установки приложения на рабочий стол Android/iOS и работы офлайн-заглушки.
 */
if ('serviceWorker' in navigator) {
    window.addEventListener('load', () => {
        navigator.serviceWorker.register('/sw.js').catch(() => {});
    });
}
