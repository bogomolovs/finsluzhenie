/**
 * Открывает модальное окно детализации операций по выбранной категории/группе расходов (отчёт 2.2).
 * Сбрасывает оформление шапки окна на красный цвет расходов и суммирует дочерние подкатегории для групп.
 *
 * @param {HTMLElement} rowEl - строка таблицы <tr> с атрибутами data-cat и data-has-children
 */
function openCategoryDetails(rowEl) {
    const catName = rowEl.getAttribute('data-cat');
    const isGroup = rowEl.getAttribute('data-has-children') === 'true';

    // Устанавливаем красное оформление шапки модального окна для расходов
    const modalHeader = document.querySelector('#catDetailModal > div > div:first-child');
    const modalTitleEl = document.getElementById('modalCatTitle');
    if (modalHeader) {
        modalHeader.style.background = '#fef2f2';
        modalHeader.style.borderBottomColor = '#dc2626';
        modalHeader.style.borderLeftColor = '#dc2626';
        modalHeader.firstElementChild.style.color = '#dc2626';
    }
    modalTitleEl.textContent = catName;

    const tbody = document.getElementById('modalCatBody');
    tbody.innerHTML = '';

    let sum = 0;
    const items = document.querySelectorAll('#hiddenExpensesData .exp-item');
    items.forEach(item => {
        const itemCat = item.getAttribute('data-cat') || '';
        const isMatch = (itemCat === catName) || itemCat.startsWith(catName + ' → ');

        if (isMatch) {
            const tr = document.createElement('tr');
            tr.style.borderBottom = '1px solid #e2e8f0';
            if (item.getAttribute('data-pm') === 'Безналичные') {
                tr.style.backgroundColor = '#f0f7ff';
            }

            const baseComment = item.getAttribute('data-comment') || '—';
            let descHtml = baseComment;
            if (isGroup && itemCat.includes(' → ')) {
                const subPart = itemCat.split(' → ')[1];
                descHtml = baseComment === '—'
                    ? `<strong>[${subPart}]</strong>`
                    : `<strong>[${subPart}]</strong> ${baseComment}`;
            }

            tr.innerHTML = `
                    <td style="padding:8px; white-space:nowrap;">${item.getAttribute('data-date')}</td>
                    <td style="padding:8px; white-space:nowrap;">${item.getAttribute('data-pm')}</td>
                    <td style="padding:8px; color:#475569;">${descHtml}</td>
                    <td style="padding:8px; text-align:right; font-weight:600; white-space:nowrap;">${item.getAttribute('data-amount')}</td>
                `;
            tbody.appendChild(tr);
            sum += parseFloat(item.getAttribute('data-raw') || '0');
        }
    });

    const formattedSum = sum.toLocaleString('ru-RU', { minimumFractionDigits: 2, maximumFractionDigits: 2 }).replace(',', '.') + ' ₽';
    document.getElementById('modalCatTotal').textContent = formattedSum;
    document.getElementById('catDetailModal').style.display = 'flex';
}

/**
 * Открывает модальное окно детализации операций по выбранной категории/группе приходов (отчёт 1.2).
 * Переключает шапку окна на зелёный стиль приходов и выводит названия подкатегорий для родительских групп.
 *
 * @param {HTMLElement} rowEl - строка таблицы <tr> с атрибутами data-cat и data-has-children
 */
function openIncomeCategoryDetails(rowEl) {
    const catName = rowEl.getAttribute('data-cat');
    const isGroup = rowEl.getAttribute('data-has-children') === 'true';

    // Устанавливаем зелёное оформление шапки модального окна для приходов
    const modalHeader = document.querySelector('#catDetailModal > div > div:first-child');
    const modalTitleEl = document.getElementById('modalCatTitle');
    if (modalHeader) {
        modalHeader.style.background = '#f0fdf4';
        modalHeader.style.borderBottomColor = '#16a34a';
        modalHeader.style.borderLeftColor = '#16a34a';
        modalHeader.firstElementChild.style.color = '#16a34a';
    }
    modalTitleEl.textContent = 'Приход: ' + catName;

    const tbody = document.getElementById('modalCatBody');
    tbody.innerHTML = '';

    let sum = 0;
    const items = document.querySelectorAll('#hiddenIncomesData .inc-item');
    items.forEach(item => {
        const itemCat = item.getAttribute('data-cat') || '';
        const isMatch = (itemCat === catName) || itemCat.startsWith(catName + ' → ');

        if (isMatch) {
            const tr = document.createElement('tr');
            tr.style.borderBottom = '1px solid #e2e8f0';
            if (item.getAttribute('data-pm') === 'Безналичные') {
                tr.style.backgroundColor = '#f0f7ff';
            }

            const baseComment = item.getAttribute('data-comment') || '—';
            let descHtml = baseComment;
            if (isGroup && itemCat.includes(' → ')) {
                const subPart = itemCat.split(' → ')[1];
                descHtml = baseComment === '—'
                    ? `<strong>[${subPart}]</strong>`
                    : `<strong>[${subPart}]</strong> ${baseComment}`;
            }

            tr.innerHTML = `
                    <td style="padding:8px; white-space:nowrap;">${item.getAttribute('data-date')}</td>
                    <td style="padding:8px; white-space:nowrap;">${item.getAttribute('data-pm')}</td>
                    <td style="padding:8px; color:#475569;">${descHtml}</td>
                    <td style="padding:8px; text-align:right; font-weight:600; color:#15803d; white-space:nowrap;">${item.getAttribute('data-amount')}</td>
                `;
            tbody.appendChild(tr);
            sum += parseFloat(item.getAttribute('data-raw') || '0');
        }
    });

    const formattedSum = sum.toLocaleString('ru-RU', { minimumFractionDigits: 2, maximumFractionDigits: 2 }).replace(',', '.') + ' ₽';
    document.getElementById('modalCatTotal').textContent = formattedSum;
    document.getElementById('catDetailModal').style.display = 'flex';
}

/**
 * Открывает модальное окно детализации расходов по выбранному проекту (субконто).
 * Переключает шапку окна на синий цвет проектов и отображает категорию перед описанием операции.
 *
 * @param {HTMLElement} rowEl - строка таблицы <tr> с атрибутом data-proj
 */
function openProjectDetails(rowEl) {
    const projName = rowEl.getAttribute('data-proj');

    // Устанавливаем синее оформление шапки модального окна для проектов
    const modalHeader = document.querySelector('#catDetailModal > div > div:first-child');
    const modalTitleEl = document.getElementById('modalCatTitle');
    if (modalHeader) {
        modalHeader.style.background = '#eff6ff';
        modalHeader.style.borderBottomColor = '#2563eb';
        modalHeader.style.borderLeftColor = '#2563eb';
        modalHeader.firstElementChild.style.color = '#1d4ed8';
    }
    modalTitleEl.textContent = 'Проект: ' + projName;

    const tbody = document.getElementById('modalCatBody');
    tbody.innerHTML = '';

    let sum = 0;
    const items = document.querySelectorAll('#hiddenProjectExpensesData .proj-exp-item');
    items.forEach(item => {
        if (item.getAttribute('data-proj') === projName) {
            const tr = document.createElement('tr');
            tr.style.borderBottom = '1px solid #e2e8f0';
            if (item.getAttribute('data-pm') === 'Безналичные') {
                tr.style.backgroundColor = '#f0f7ff';
            }

            const cat = item.getAttribute('data-cat') || '';
            const comment = item.getAttribute('data-comment') || '';
            const desc = comment ? `<strong>[${cat}]</strong> ${comment}` : `<strong>[${cat}]</strong>`;

            tr.innerHTML = `
                    <td style="padding:8px; white-space:nowrap;">${item.getAttribute('data-date')}</td>
                    <td style="padding:8px; white-space:nowrap;">${item.getAttribute('data-pm')}</td>
                    <td style="padding:8px; color:#475569;">${desc}</td>
                    <td style="padding:8px; text-align:right; font-weight:600; white-space:nowrap;">${item.getAttribute('data-amount')}</td>
                `;
            tbody.appendChild(tr);
            sum += parseFloat(item.getAttribute('data-raw') || '0');
        }
    });

    const formattedSum = sum.toLocaleString('ru-RU', { minimumFractionDigits: 2, maximumFractionDigits: 2 }).replace(',', '.') + ' ₽';
    document.getElementById('modalCatTotal').textContent = formattedSum;
    document.getElementById('catDetailModal').style.display = 'flex';
}

/**
 * Закрывает модальное окно детализации операций.
 */
function closeCategoryDetails() {
    document.getElementById('catDetailModal').style.display = 'none';
}

/**
 * Сворачивает или разворачивает карточку отчёта при клике по её заголовку.
 *
 * @param {HTMLElement} headerEl - элемент заголовка карточки (.collapsible-header)
 */
function toggleReportCard(headerEl) {
    const card = headerEl.closest('.card');
    const arrow = headerEl.querySelector('.toggle-arrow');
    const isCollapsed = card.classList.toggle('collapsed');
    if (arrow) {
        arrow.textContent = isCollapsed ? '▸' : '▾';
    }
}
// =========================================================================
// Постраничный вывод (пагинация по 20 строк) для таблиц 1.1 Приход и 2.1 Расход
// =========================================================================

const INC_PAGE_SIZE = 20;
let incCurrentPage = 0;

/**
 * Отрисовывает текущую страницу таблицы приходов (отчёт 1.1) по 20 строк.
 */
function renderIncomePage() {
    const tbody = document.getElementById('incomeTableBody');
    const pager = document.getElementById('incomePagination');
    if (!tbody || !pager) return;

    const rows = Array.from(tbody.querySelectorAll('tr'));
    if (rows.length <= INC_PAGE_SIZE) {
        pager.style.display = 'none';
        return;
    }

    const totalPages = Math.ceil(rows.length / INC_PAGE_SIZE);
    if (incCurrentPage >= totalPages) incCurrentPage = totalPages - 1;
    if (incCurrentPage < 0) incCurrentPage = 0;

    const start = incCurrentPage * INC_PAGE_SIZE;
    const end = start + INC_PAGE_SIZE;

    rows.forEach((row, idx) => {
        row.style.display = (idx >= start && idx < end) ? '' : 'none';
    });

    pager.style.display = 'flex';
    document.getElementById('incPageInfo').textContent = `Страница ${incCurrentPage + 1} из ${totalPages} (всего записей: ${rows.length})`;
    document.getElementById('incPrevBtn').style.visibility = (incCurrentPage > 0) ? 'visible' : 'hidden';
    document.getElementById('incNextBtn').style.visibility = (incCurrentPage < totalPages - 1) ? 'visible' : 'hidden';
}

/**
 * Переключает страницу таблицы приходов вперёд (+1) или назад (-1).
 */
function changeIncomePage(delta) {
    incCurrentPage += delta;
    renderIncomePage();
}

const EXP_PAGE_SIZE = 20;
let expCurrentPage = 0;

/**
 * Отрисовывает текущую страницу таблицы расходов (отчёт 2.1) по 20 строк.
 */
function renderExpensePage() {
    const tbody = document.getElementById('expenseTableBody');
    const pager = document.getElementById('expensePagination');
    if (!tbody || !pager) return;

    const rows = Array.from(tbody.querySelectorAll('tr'));
    if (rows.length <= EXP_PAGE_SIZE) {
        pager.style.display = 'none';
        return;
    }

    const totalPages = Math.ceil(rows.length / EXP_PAGE_SIZE);
    if (expCurrentPage >= totalPages) expCurrentPage = totalPages - 1;
    if (expCurrentPage < 0) expCurrentPage = 0;

    const start = expCurrentPage * EXP_PAGE_SIZE;
    const end = start + EXP_PAGE_SIZE;

    rows.forEach((row, idx) => {
        row.style.display = (idx >= start && idx < end) ? '' : 'none';
    });

    pager.style.display = 'flex';
    document.getElementById('expPageInfo').textContent = `Страница ${expCurrentPage + 1} из ${totalPages} (всего записей: ${rows.length})`;
    document.getElementById('expPrevBtn').style.visibility = (expCurrentPage > 0) ? 'visible' : 'hidden';
    document.getElementById('expNextBtn').style.visibility = (expCurrentPage < totalPages - 1) ? 'visible' : 'hidden';
}

/**
 * Переключает страницу таблицы расходов вперёд (+1) или назад (-1).
 */
function changeExpensePage(delta) {
    expCurrentPage += delta;
    renderExpensePage();
}

// Инициализация пагинации при загрузке страницы
document.addEventListener('DOMContentLoaded', () => {
    renderIncomePage();
    renderExpensePage();
});

// Перед браузерной печатью разворачиваем все строки таблиц прихода и расхода целиком
window.addEventListener('beforeprint', () => {
    const incBody = document.getElementById('incomeTableBody');
    const expBody = document.getElementById('expenseTableBody');
    if (incBody) incBody.querySelectorAll('tr').forEach(r => r.style.display = '');
    if (expBody) expBody.querySelectorAll('tr').forEach(r => r.style.display = '');
});

/**
 * Запускает печать только одной выбранной карточки отчёта (скрывая остальные карточки и верхнюю сводку).
 *
 * @param {HTMLElement} btnEl - кнопка принтера (🖨) внутри заголовка карточки
 */
function printSingleCard(btnEl) {
    const card = btnEl.closest('.card');
    const periodHeader = document.getElementById('printPeriodHeader');
    if (periodHeader) {
        const customPeriod = card.getAttribute('data-custom-period');
        periodHeader.textContent = customPeriod ? customPeriod : periodHeader.getAttribute('data-default-period');
    }

    document.querySelectorAll('.card.print-target').forEach(c => c.classList.remove('print-target'));
    card.classList.add('print-target');
    document.body.classList.add('printing-single');

    window.print();
}

// Восстановление пагинации и видимости всех карточек после завершения печати
window.addEventListener('afterprint', () => {
    document.body.classList.remove('printing-single');
    document.querySelectorAll('.card.print-target').forEach(c => c.classList.remove('print-target'));
    const periodHeader = document.getElementById('printPeriodHeader');
    if (periodHeader) {
        periodHeader.textContent = periodHeader.getAttribute('data-default-period');
    }
    renderIncomePage();
    renderExpensePage();
});
/**
 * Универсальная сортировка строк таблицы отчёта по клику на заголовок столбца.
 * Закреплённые строки (data-pinned="true", например остаток подотчёта) всегда остаются внизу перед итогом.
 *
 * @param {string} tableId - ID сортируемой таблицы
 * @param {number} colIndex - порядковый индекс столбца (начиная с 0)
 * @param {string} type - тип сортировки: 'text', 'number' или 'date'
 */
function sortReportTable(tableId, colIndex, type) {
    const table = document.getElementById(tableId);
    if (!table) return;
    const tbody = table.querySelector('tbody');
    if (!tbody) return;

    const rows = Array.from(tbody.querySelectorAll('tr')).filter(r => r.children.length > 1);
    if (rows.length <= 1) return;

    const currentCol = table.dataset.sortCol;
    const currentDir = table.dataset.sortDir;
    const nextDir = (currentCol === String(colIndex) && currentDir === 'asc') ? 'desc' : 'asc';

    table.dataset.sortCol = String(colIndex);
    table.dataset.sortDir = nextDir;

    table.querySelectorAll('thead th .sort-icon').forEach((icon, idx) => {
        if (idx === colIndex) {
            icon.textContent = nextDir === 'asc' ? '▲' : '▼';
            icon.style.color = '#1e293b';
        } else {
            icon.textContent = '⇅';
            icon.style.color = '#94a3b8';
        }
    });

    const regularRows = rows.filter(r => r.dataset.pinned !== 'true');
    const pinnedRows = rows.filter(r => r.dataset.pinned === 'true');

    regularRows.sort((rowA, rowB) => {
        const cellA = rowA.children[colIndex];
        const cellB = rowB.children[colIndex];
        const valA = (cellA.getAttribute('data-sort-val') || cellA.textContent || '').trim();
        const valB = (cellB.getAttribute('data-sort-val') || cellB.textContent || '').trim();

        let cmp = 0;
        if (type === 'number') {
            cmp = (parseFloat(valA) || 0) - (parseFloat(valB) || 0);
        } else if (type === 'date') {
            cmp = valA.localeCompare(valB);
        } else {
            cmp = valA.localeCompare(valB, 'ru', { sensitivity: 'base' });
        }
        return nextDir === 'asc' ? cmp : -cmp;
    });

    regularRows.forEach(r => tbody.appendChild(r));
    pinnedRows.forEach(r => tbody.appendChild(r));

    if (tableId === 'incomesTable' && typeof renderIncomePage === 'function') {
        incCurrentPage = 0;
        renderIncomePage();
    }
    if (tableId === 'expensesTable' && typeof renderExpensePage === 'function') {
        expCurrentPage = 0;
        renderExpensePage();
    }
}

/**
 * Выполняет AJAX-поиск операций по всей базе без ограничения дат по введённой подстроке описания (блок 5).
 */
async function filterByDescription() {
    const input = document.getElementById('descSearchInput');
    const typeSelect = document.getElementById('descSearchType');
    const tbody = document.getElementById('descSearchBody');
    if (!tbody) return;

    const query = (input ? input.value : '').trim();
    const typeFilter = typeSelect ? typeSelect.value : 'EXPENSE';

    if (!query) {
        tbody.innerHTML = '<tr><td colspan="6" style="padding:16px; text-align:center; color:#94a3b8;">Введите слово из описания и нажмите «Найти»</td></tr>';
        document.getElementById('descSearchTotal').textContent = '0.00 ₽';
        document.getElementById('descSearchFooterTotal').textContent = '0.00 ₽';
        document.getElementById('descSearchCount').textContent = '(0 поз.)';
        return;
    }

    tbody.innerHTML = '<tr><td colspan="6" style="padding:16px; text-align:center; color:#64748b;">Поиск...</td></tr>';

    try {
        const url = '/api/reports/search-by-description?query=' + encodeURIComponent(query) + '&type=' + encodeURIComponent(typeFilter);
        const resp = await fetch(url);
        const rows = await resp.json();

        if (!rows || rows.length === 0) {
            tbody.innerHTML = '<tr><td colspan="6" style="padding:16px; text-align:center; color:#94a3b8;">По заданному описанию операций не найдено</td></tr>';
            document.getElementById('descSearchTotal').textContent = '0.00 ₽';
            document.getElementById('descSearchFooterTotal').textContent = '0.00 ₽';
            document.getElementById('descSearchCount').textContent = '(0 поз.)';
            return;
        }

        let html = '';
        let sum = 0;

        rows.forEach(r => {
            const isIncome = r.type === 'INCOME';
            const rawVal = Number(r.amount || 0);
            sum += (!isIncome && typeFilter === 'ALL') ? -rawVal : rawVal;

            const rowBg = r.isNonCash ? 'background-color: #f0f7ff;' : '';
            const color = isIncome ? '#16a34a' : '#dc2626';
            const sign = isIncome ? '+' : '-';
            const formattedAmount = sign + rawVal.toLocaleString('ru-RU', { minimumFractionDigits: 2, maximumFractionDigits: 2 }).replace(',', '.') + ' ₽';

            html += `<tr style="${rowBg}">
                    <td style="white-space: nowrap;">${r.date}</td>
                    <td style="white-space: nowrap; color: ${color}; font-weight: 600;">${r.typeTitle}</td>
                    <td style="white-space: nowrap;">${r.paymentMethod}</td>
                    <td style="white-space: nowrap;">${r.category}</td>
                    <td>${r.comment || '—'}</td>
                    <td class="text-right" style="font-weight: 600; color: ${color}; white-space: nowrap;">${formattedAmount}</td>
                </tr>`;
        });

        tbody.innerHTML = html;

        const formattedSum = sum.toLocaleString('ru-RU', { minimumFractionDigits: 2, maximumFractionDigits: 2 }).replace(',', '.') + ' ₽';
        document.getElementById('descSearchTotal').textContent = formattedSum;
        document.getElementById('descSearchFooterTotal').textContent = formattedSum;
        document.getElementById('descSearchCount').textContent = `(${rows.length} поз.)`;

        const cardEl = tbody.closest('.card');
        if (cardEl) {
            cardEl.setAttribute('data-custom-period', `Выборка операций по описанию «${query}» (за весь период)`);
        }
    } catch (e) {
        tbody.innerHTML = '<tr><td colspan="6" style="padding:16px; text-align:center; color:#dc2626;">Ошибка при выполнении поиска</td></tr>';
    }
}

/**
 * Формирует URL с текущими параметрами поиска по описанию и запускает скачивание
 * архива LimeReport (search_by_description.lrd).
 *
 * @param {HTMLElement} btn - ссылка/кнопка с логотипом LimeReport в заголовке блока 5
 */
function downloadSearchLimeReport(btn) {
    const card = btn.closest('.card');
    const queryInput = card ? card.querySelector('input[type="text"], input[type="search"]') : null;
    const typeSelect = card ? card.querySelector('select') : null;

    const query = queryInput ? queryInput.value.trim() : '';
    const type = typeSelect ? typeSelect.value : 'EXPENSE';

    const params = new URLSearchParams({
        formName: 'search_by_description',
        query: query,
        type: type
    });
    window.location.href = '/reports/limereport?' + params.toString();
}
