/**
 * Скрипт интерактивного изменения и сохранения ширины столбцов «Журнала операций» («ФинСлужение»).
 * <p>
 * Возможности модуля:
 * <ul>
 *   <li>Перетаскивание правых границ заголовков таблицы мышью (ПК) и касанием (смартфоны / планшеты);</li>
 *   <li>Автоматическое определение типа клиентского приложения ({@code desktop}, {@code mobile}, {@code pwa});</li>
 *   <li>Сохранение и загрузка персональных настроек ширины для каждого пользователя и устройства через {@code UiPreferencesController};</li>
 *   <li>Сброс ширины столбцов к значениям по умолчанию по кнопке в шапке журнала.</li>
 * </ul>
 */

document.addEventListener('DOMContentLoaded', function () {
    const table = document.getElementById('journalTable');
    if (!table) return;

    const resetBtn = document.getElementById('resetColWidthsBtn');
    const headers = Array.from(table.querySelectorAll('thead th'));
    if (headers.length === 0) return;

    function detectDeviceType() {
        if (window.matchMedia && window.matchMedia('(display-mode: standalone)').matches) return 'pwa';
        if (window.innerWidth <= 768) return 'mobile';
        return 'desktop';
    }

    const deviceType = detectDeviceType();
    const csrfInput = document.querySelector('input[name="_csrf"]');
    const csrfToken = csrfInput ? csrfInput.value : '';

    function applyWidths(widths) {
        if (!Array.isArray(widths) || widths.length !== headers.length) return;
        table.style.tableLayout = 'fixed';
        headers.forEach((th, idx) => {
            if (widths[idx] >= 45) {
                th.style.width = widths[idx] + 'px';
            }
        });
        if (resetBtn) resetBtn.style.display = 'inline-block';
    }

    function saveWidthsToServer(widths) {
        fetch('/api/ui/journal-columns?device=' + encodeURIComponent(deviceType), {
            method: 'POST',
            headers: {
                'Content-Type': 'application/json',
                'X-CSRF-TOKEN': csrfToken
            },
            body: JSON.stringify(widths)
        }).catch(() => {});
    }

    window.resetJournalColumnWidths = function () {
        table.style.tableLayout = '';
        headers.forEach(th => th.style.width = '');
        if (resetBtn) resetBtn.style.display = 'none';
        saveWidthsToServer([]);
    };

    fetch('/api/ui/journal-columns?device=' + encodeURIComponent(deviceType))
        .then(r => r.ok ? r.json() : null)
        .then(data => {
            if (data && Array.isArray(data.widths) && data.widths.length === headers.length) {
                applyWidths(data.widths);
            }
        })
        .catch(() => {});

    headers.forEach((th, index) => {
        th.style.position = 'relative';
        const resizer = document.createElement('div');
        resizer.className = 'col-resizer';
        resizer.style.cssText = 'position:absolute;top:0;right:0;width:14px;height:100%;cursor:col-resize;z-index:10;touch-action:none;border-right:3px solid #94a3b8;';
        th.appendChild(resizer);

        let startX = 0;
        let startWidth = 0;

        const onPointerMove = (e) => {
            const newWidth = Math.max(50, Math.round(startWidth + (e.clientX - startX)));
            th.style.width = newWidth + 'px';
        };

        const onPointerUp = () => {
            resizer.style.borderRightColor = '#94a3b8';
            document.removeEventListener('pointermove', onPointerMove);
            document.removeEventListener('pointerup', onPointerUp);

            const currentWidths = headers.map(h => Math.round(h.getBoundingClientRect().width));
            if (resetBtn) resetBtn.style.display = 'inline-block';
            saveWidthsToServer(currentWidths);
        };

        resizer.addEventListener('pointerdown', (e) => {
            e.preventDefault();
            e.stopPropagation();
            const initialWidths = headers.map(h => Math.round(h.getBoundingClientRect().width));
            table.style.tableLayout = 'fixed';
            headers.forEach((h, i) => h.style.width = initialWidths[i] + 'px');

            startX = e.clientX;
            startWidth = initialWidths[index];
            resizer.style.borderRightColor = '#2563eb';

            document.addEventListener('pointermove', onPointerMove);
            document.addEventListener('pointerup', onPointerUp);
        });
    });
});
