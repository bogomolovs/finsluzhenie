/**
 * Скрипт управления модальными окнами главной страницы («ФинСлужение»).
 * <p>
 * Отвечает за открытие, заполнение данными и закрытие модальных окон, доступных роли {@code CASHIER}:
 * <ul>
 *   <li>Окно редактирования операций прихода и расхода ({@code openEditModal}) с защитой смены типа для подотчётов;</li>
 *   <li>Окно просмотра последних записей аудит-лога ({@code openLogsModal}, {@code closeLogsModal}, {@code loadRecentLogs});</li>
 *   <li>Окна редактирования и удаления категорий расходов ({@code openCatModal}) и приходов ({@code openIncomeCatModal}).</li>
 * </ul>
 */

/**
 * Открывает и заполняет модальное окно редактирования финансовой операции.
 *
 * @param {HTMLElement} btn кнопка редактирования строки журнала с data-атрибутами операции
 */
function openEditModal(btn) {
    const isIncome = btn.dataset.income === 'true';
    const hasChildren = btn.dataset.hasChildren === 'true';

    document.getElementById('editTitle').textContent = isIncome ? 'Редактировать приход' : 'Редактировать расход';
    document.getElementById('editForm').action = '/transaction/edit/' + btn.dataset.id;

    const pmSelect = document.getElementById('editPm');
    const catSelect = document.getElementById('editCat');
    const incomeCatSelect = document.getElementById('editIncomeCat');

    pmSelect.value = btn.dataset.pm;
    document.getElementById('editAmount').value = btn.dataset.amount;
    document.getElementById('editDate').value = btn.dataset.date;
    document.getElementById('editComment').value = btn.dataset.comment || '';

    const subCatGroup = document.getElementById('editExpenseSubCatGroup');
    const subCatSelect = document.getElementById('editSubCat');
    const incomeSubCatGroup = document.getElementById('editIncomeSubCatGroup');
    const incomeSubCatSelect = document.getElementById('editIncomeSubCat');
    const editProjectGroup = document.getElementById('editProjectGroup');
    const editProject = document.getElementById('editProject');

    document.getElementById('editIncomeCatGroup').style.display = isIncome ? 'block' : 'none';
    if (incomeSubCatGroup) incomeSubCatGroup.style.display = isIncome ? 'block' : 'none';
    document.getElementById('editExpenseCatGroup').style.display = isIncome ? 'none' : 'block';
    if (subCatGroup) subCatGroup.style.display = (isIncome || hasChildren) ? 'none' : 'block';
    if (editProjectGroup) editProjectGroup.style.display = isIncome ? 'none' : 'block';

    if (isIncome) {
        incomeCatSelect.value = btn.dataset.incomecat || '';
        if (typeof onEditIncomeCategoryChange === 'function') {
            onEditIncomeCategoryChange(btn.dataset.incomecat || '', btn.dataset.incomesubcat || '');
        } else if (incomeSubCatSelect) {
            incomeSubCatSelect.value = btn.dataset.incomesubcat || '';
        }
        if (subCatSelect) subCatSelect.value = '';
        if (editProject) editProject.value = '';
    } else {
        catSelect.value = btn.dataset.cat;
        if (typeof onEditCategoryChange === 'function') {
            onEditCategoryChange(btn.dataset.cat, btn.dataset.subcat || '');
        } else if (subCatSelect) {
            subCatSelect.value = btn.dataset.subcat || '';
        }
        if (incomeSubCatSelect) incomeSubCatSelect.value = '';
        if (editProject) editProject.value = '';
    }

    // Поле выбора счета доступно всегда (в том числе для записи "Подотчет")
    pmSelect.style.pointerEvents = 'auto';
    pmSelect.style.backgroundColor = '#ffffff';
    pmSelect.style.color = '#1e293b';

    // Запрещаем менять тип с "Подотчет" на другой, если есть дочерние записи
    catSelect.style.pointerEvents = hasChildren ? 'none' : 'auto';
    catSelect.style.backgroundColor = hasChildren ? '#f1f5f9' : '#ffffff';
    catSelect.style.color = hasChildren ? '#64748b' : '#1e293b';

    document.getElementById('editModal').style.display = 'flex';

}

/**
 * Открывает модальное окно просмотра последних записей лога и запускает их загрузку.
 */
function openLogsModal() {
    document.getElementById('logsModal').style.display = 'flex';
    document.body.style.overflow = 'hidden';
    loadRecentLogs();
}

/**
 * Закрывает модальное окно просмотра логов и восстанавливает прокрутку страницы.
 */
function closeLogsModal() {
    document.getElementById('logsModal').style.display = 'none';
    document.body.style.overflow = '';
}

/**
 * Загружает последние записи из файла журнала сервера и выводит их с цветовой подсветкой уровней.
 */
async function loadRecentLogs() {
    const box = document.getElementById('logsModalBox');
    box.textContent = 'Загрузка...';
    try {
        const resp = await fetch('/service/log/recent');
        const lines = await resp.json();
        box.innerHTML = lines.map(line => {
            const escaped = line.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;');
            const color = line.includes('ERROR') ? '#f87171' : (line.includes('WARN') ? '#fbbf24' : '#e2e8f0');
            return `<div style="color:${color}; border-bottom:1px solid #1e293b; padding:4px 0;">${escaped}</div>`;
        }).join('');
        box.scrollTop = box.scrollHeight;
    } catch (e) {
        box.textContent = 'Не удалось загрузить лог: ' + e.message;
    }
}

/**
 * Открывает модальное окно редактирования или удаления категории расхода.
 *
 * @param {HTMLElement} btn кнопка настройки категории расхода
 */
function openCatModal(btn) {
    const id = btn.dataset.id;
    document.getElementById('catNameInput').value = btn.dataset.name;
    document.getElementById('catEditForm').action = '/category/edit/' + id;
    document.getElementById('catDeleteForm').action = '/category/delete/' + id;
    document.getElementById('catModal').style.display = 'flex';
}

/**
 * Открывает модальное окно редактирования или удаления категории прихода.
 *
 * @param {HTMLElement} btn кнопка настройки категории прихода
 */
function openIncomeCatModal(btn) {
    const id = btn.dataset.id;
    document.getElementById('incomeCatNameInput').value = btn.dataset.name;
    document.getElementById('incomeCatEditForm').action = '/income-category/edit/' + id;
    document.getElementById('incomeCatDeleteForm').action = '/income-category/delete/' + id;
    document.getElementById('incomeCatModal').style.display = 'flex';
}
/**
 * Автоматически заполняет поля даты начала, даты окончания и примечания
 * в модальном окне закрытия периода при нажатии на кнопку быстрого выбора квартала (I–IV кв.).
 *
 * @param {number} year - календарный год (например, 2026)
 * @param {number} q - порядковый номер квартала (от 1 до 4)
 */
function fillQuarter(year, q) {
    const quarters = {
        1: { start: `${year}-01-01`, end: `${year}-03-31`, name: `I квартал ${year}` },
        2: { start: `${year}-04-01`, end: `${year}-06-30`, name: `II квартал ${year}` },
        3: { start: `${year}-07-01`, end: `${year}-09-30`, name: `III квартал ${year}` },
        4: { start: `${year}-10-01`, end: `${year}-12-31`, name: `IV квартал ${year}` }
    };
    const item = quarters[q];
    if (!item) return;
    document.getElementById('pcStartDate').value = item.start;
    document.getElementById('pcEndDate').value = item.end;
    document.getElementById('pcComment').value = item.name;
}
async function initDbViewerTables() {
    const sel = document.getElementById('dbViewerTableSelect');
    if (!sel) return;
    const prev = sel.value;
    try {
        const resp = await fetch('/api/db/tables');
        if (!resp.ok) return;
        const tables = await resp.json();
        sel.innerHTML = '<option value="">— Выберите таблицу —</option>';
        tables.forEach(t => {
            const opt = document.createElement('option');
            opt.value = t;
            opt.textContent = t;
            sel.appendChild(opt);
        });
        if (prev && tables.includes(prev)) {
            sel.value = prev;
            loadDbTablePreview(prev);
        }
    } catch (e) {
        console.error('Ошибка загрузки списка таблиц:', e);
    }
}

async function loadDbTablePreview(tableName) {
    const box = document.getElementById('dbViewerContainer');
    if (!box) return;
    if (!tableName) {
        box.innerHTML = '<div style="padding:16px; text-align:center; color:#94a3b8;">Выберите таблицу из списка</div>';
        return;
    }
    box.innerHTML = '<div style="padding:16px; text-align:center; color:#64748b;">Загрузка...</div>';
    try {
        const whereVal = document.getElementById('dbViewerWhereInput')?.value || '';
        const url = '/api/db/table/' + encodeURIComponent(tableName) + (whereVal.trim() ? '?where=' + encodeURIComponent(whereVal.trim()) : '');
        const resp = await fetch(url);
        const data = await resp.json();
        if (!resp.ok) {
            box.innerHTML = '<div style="padding:16px; color:#dc2626;">' + (data.error || 'Ошибка загрузки') + '</div>';
            return;
        }
        if (!data.rows || !data.rows.length) {
            box.innerHTML = '<div style="padding:16px; text-align:center; color:#94a3b8;">Таблица пуста (0 записей)</div>';
            return;
        }

        let html = '<table style="width:100%; border-collapse:collapse; font-size:12px;"><thead><tr style="background:#f1f5f9; position:sticky; top:0;">';
        data.columns.forEach(c => {
            html += '<th style="padding:6px 8px; border-bottom:1px solid #cbd5e1; text-align:left; white-space:nowrap;">' + c + '</th>';
        });
        html += '</tr></thead><tbody>';
        data.rows.forEach(row => {
            html += '<tr style="border-bottom:1px solid #e2e8f0;">';
            data.columns.forEach(c => {
                const raw = row[c];
                const val = (raw === null || raw === undefined) ? '<span style="color:#94a3b8;">NULL</span>' : String(raw);
                const title = (raw === null || raw === undefined) ? 'NULL' : String(raw).replace(/"/g, '&quot;');
                html += '<td style="padding:5px 8px; white-space:nowrap; max-width:260px; overflow:hidden; text-overflow:ellipsis;" title="' + title + '">' + val + '</td>';
            });
            html += '</tr>';
        });
        html += '</tbody></table>';
        box.innerHTML = html;
    } catch (e) {
        box.innerHTML = '<div style="padding:16px; color:#dc2626;">Ошибка соединения с сервером</div>';
    }
}
