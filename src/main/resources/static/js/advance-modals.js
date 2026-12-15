/**
 * Скрипт управления модальным окном редактирования позиции подотчёта («ФинСлужение»).
 * <p>
 * Заполняет поля формы редактирования чека (категория расхода, проект, сумма, дата, комментарий)
 * на основе data-атрибутов выбранной строки и открывает модальное окно {@code advanceEditModal}.
 * Доступно и подключается только для пользователей с ролью {@code CASHIER}.
 */
function openAdvanceEditModal(btn) {
    const parentId = btn.dataset.parentId;
    const id = btn.dataset.id;
    document.getElementById('advanceEditForm').action = '/advance/' + parentId + '/edit/' + id;
    document.getElementById('advEditCat').value = btn.dataset.cat;
    filterAdvSubCats('advEditSubCat', btn.dataset.cat, btn.dataset.subcat || '');
    const advEditProject = document.getElementById('advEditProject');
    if (advEditProject) {
        advEditProject.value = btn.dataset.project || '';
    }
    document.getElementById('advEditAmount').value = btn.dataset.amount;
    document.getElementById('advEditDate').value = btn.dataset.date;
    document.getElementById('advEditComment').value = btn.dataset.comment;
    document.getElementById('advanceEditModal').style.display = 'flex';
}
let advSubCategoriesCache = [];

document.addEventListener('DOMContentLoaded', () => {
    const seenIds = new Set();
    document.querySelectorAll('#advSubCat option, #advEditSubCat option').forEach(opt => {
        if (opt.value && !seenIds.has(opt.value)) {
            seenIds.add(opt.value);
            advSubCategoriesCache.push({
                id: Number(opt.value),
                parentId: Number(opt.dataset.parentId),
                name: opt.textContent.trim()
            });
        }
    });
    const advCat = document.getElementById('advCat');
    if (advCat && advCat.value) {
        filterAdvSubCats('advSubCat', advCat.value, '');
    }
});

function filterAdvSubCats(selectId, parentId, presetSubId) {
    const sel = document.getElementById(selectId);
    if (!sel) return;
    const pid = Number(parentId);
    const matching = advSubCategoriesCache.filter(s => s.parentId === pid);

    sel.innerHTML = '';
    const emptyOpt = document.createElement('option');
    emptyOpt.value = '';
    emptyOpt.textContent = matching.length ? '— Без подкатегории —' : '— Подкатегорий нет —';
    sel.appendChild(emptyOpt);

    matching.forEach(s => {
        const opt = document.createElement('option');
        opt.value = s.id;
        opt.dataset.parentId = s.parentId;
        opt.textContent = s.name;
        sel.appendChild(opt);
    });
    sel.value = presetSubId ? String(presetSubId) : '';
}
