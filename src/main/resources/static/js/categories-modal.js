/**
 * Управление двухуровневыми справочниками категорий и подкатегорий расходов и приходов (AJAX/JSON)
 * + каскадная фильтрация списков на главной странице и перенос подкатегории за текущий год.
 */
let allRootCategories = [];
let allSubCategories = [];
let usedCatIdsSet = new Set();
let selectedRootCatId = null;

let allRootIncomeCategories = [];
let allIncomeSubCategories = [];
let usedIncomeCatIdsSet = new Set();
let selectedRootIncomeCatId = null;

document.addEventListener('DOMContentLoaded', () => {
    // 1. Инициализация справочника расходов
    document.querySelectorAll('#expenseCategorySelect option').forEach(opt => {
        if (opt.value) {
            allRootCategories.push({ id: Number(opt.value), name: opt.textContent.trim() });
        }
    });
    document.querySelectorAll('#expenseSubCategorySelect option').forEach(opt => {
        if (opt.value) {
            allSubCategories.push({
                id: Number(opt.value),
                parentId: Number(opt.dataset.parentId),
                name: opt.textContent.trim()
            });
        }
    });

    const catModal = document.getElementById('categoriesManageModal');
    if (catModal && catModal.dataset.usedIds) {
        catModal.dataset.usedIds.split(',').forEach(idStr => {
            const num = Number(idStr.trim());
            if (num) usedCatIdsSet.add(num);
        });
    }

    const mainExpCatSelect = document.getElementById('expenseCategorySelect');
    if (mainExpCatSelect) {
        onExpenseCategoryChange(mainExpCatSelect.value);
    }

    // 2. Инициализация справочника приходов
    document.querySelectorAll('#incomeCategorySelect option').forEach(opt => {
        if (opt.value) {
            allRootIncomeCategories.push({ id: Number(opt.value), name: opt.textContent.trim() });
        }
    });
    document.querySelectorAll('#incomeSubCategorySelect option').forEach(opt => {
        if (opt.value) {
            allIncomeSubCategories.push({
                id: Number(opt.value),
                parentId: Number(opt.dataset.parentId),
                name: opt.textContent.trim()
            });
        }
    });

    const incomeCatModal = document.getElementById('incomeCategoriesManageModal');
    if (incomeCatModal && incomeCatModal.dataset.usedIds) {
        incomeCatModal.dataset.usedIds.split(',').forEach(idStr => {
            const num = Number(idStr.trim());
            if (num) usedIncomeCatIdsSet.add(num);
        });
    }

    const mainIncomeCatSelect = document.getElementById('incomeCategorySelect');
    if (mainIncomeCatSelect) {
        onIncomeCategoryChange(mainIncomeCatSelect.value);
    }
});

// ==================== ДВУХУРОВНЕВЫЙ СПРАВОЧНИК КАТЕГОРИЙ И ПОДКАТЕГОРИЙ РАСХОДОВ ====================

function onExpenseCategoryChange(categoryId) {
    filterSubCategorySelect('expenseSubCategorySelect', categoryId, '');
}

function onEditCategoryChange(categoryId, presetSubCatId = '') {
    filterSubCategorySelect('editSubCat', categoryId, presetSubCatId);
}

function filterSubCategorySelect(selectId, parentId, selectedSubId) {
    const subSelect = document.getElementById(selectId);
    if (!subSelect) return;

    const pid = Number(parentId);
    const matching = pid ? allSubCategories.filter(s => s.parentId === pid) : [];

    subSelect.innerHTML = '';
    const emptyOpt = document.createElement('option');
    emptyOpt.value = '';
    emptyOpt.textContent = matching.length ? '— Без подкатегории —' : '— Подкатегорий нет —';
    subSelect.appendChild(emptyOpt);

    matching.forEach(s => {
        const opt = document.createElement('option');
        opt.value = s.id;
        opt.dataset.parentId = s.parentId;
        opt.textContent = s.name;
        subSelect.appendChild(opt);
    });

    subSelect.value = selectedSubId ? String(selectedSubId) : '';
}

function openCategoriesManageModal(preselectParentId) {
    const editableRoots = allRootCategories.filter(c => !c.name || c.name.trim().toLowerCase() !== 'подотчет');
    if (preselectParentId) {
        const pid = Number(preselectParentId);
        const isEditable = editableRoots.some(c => c.id === pid);
        selectedRootCatId = isEditable ? pid : (editableRoots.length ? editableRoots[0].id : null);
    } else if (!selectedRootCatId && editableRoots.length) {
        selectedRootCatId = editableRoots[0].id;
    }

    const alertBox = document.getElementById('categoriesModalAlert');
    if (alertBox) alertBox.style.display = 'none';

    renderTwoLevelCategoriesModal();
    document.getElementById('categoriesManageModal').style.display = 'flex';
}

function showCatModalAlert(msg, isError) {
    const box = document.getElementById('categoriesModalAlert');
    if (!box) return;
    box.style.display = 'block';
    box.style.background = isError ? '#fee2e2' : '#dcfce7';
    box.style.color = isError ? '#b91c1c' : '#15803d';
    box.style.border = isError ? '1px solid #f87171' : '1px solid #4ade80';
    box.textContent = (isError ? '❌ ' : '✅ ') + msg;
}

async function sendCategoryApi(url, formData) {
    const csrfInput = document.querySelector('input[name="_csrf"]');
    const headers = csrfInput ? { 'X-CSRF-TOKEN': csrfInput.value } : {};
    try {
        const resp = await fetch(url, { method: 'POST', headers, body: formData });
        const data = await resp.json();
        if (!resp.ok) {
            showCatModalAlert(data.error || 'Ошибка операции', true);
            return false;
        }
        allRootCategories = data.categories || [];
        allSubCategories = data.subCategories || [];
        usedCatIdsSet = new Set(data.usedIds || []);
        showCatModalAlert(data.message, false);
        refreshPageCategorySelects();
        renderTwoLevelCategoriesModal();
        return true;
    } catch (e) {
        showCatModalAlert('Ошибка соединения с сервером', true);
        return false;
    }
}

async function submitAddCategoryOrSub(event, isSub) {
    event.preventDefault();
    const input = document.getElementById(isSub ? 'newSubCatName' : 'newRootCatName');
    const fd = new FormData();
    fd.append('name', input.value);
    if (isSub && selectedRootCatId) fd.append('parentId', selectedRootCatId);
    if (await sendCategoryApi('/api/categories/add', fd)) {
        input.value = '';
    }
}

async function renameCatOrSub(id, oldName) {
    const newName = prompt('Новое название:', oldName);
    if (!newName || !newName.trim() || newName.trim() === oldName) return;
    const fd = new FormData();
    fd.append('name', newName.trim());
    await sendCategoryApi('/api/categories/edit/' + id, fd);
}

async function deleteCatOrSub(id) {
    if (!confirm('Удалить выбранную запись?')) return;
    await sendCategoryApi('/api/categories/delete/' + id, new FormData());
}

async function moveSubCategory(subId, targetParentId) {
    if (!targetParentId) return;
    const msg = 'Перенести эту подкатегорию в выбранную категорию для операций текущего года? (История прошлых лет сохранится без изменений)';
    if (!confirm(msg)) {
        renderTwoLevelCategoriesModal();
        return;
    }
    const fd = new FormData();
    fd.append('targetParentId', targetParentId);
    await sendCategoryApi('/api/categories/move/' + subId, fd);
}
function refreshPageCategorySelects() {
    ['expenseCategorySelect', 'editCat'].forEach(selId => {
        const sel = document.getElementById(selId);
        if (!sel) return;
        const prev = sel.value;
        sel.innerHTML = '';
        allRootCategories.forEach(c => {
            const opt = document.createElement('option');
            opt.value = c.id;
            opt.textContent = c.name;
            sel.appendChild(opt);
        });
        if (prev) sel.value = prev;
    });
    const mainCat = document.getElementById('expenseCategorySelect');
    if (mainCat) onExpenseCategoryChange(mainCat.value);
}

function renderTwoLevelCategoriesModal() {
    const rootList = document.getElementById('rootCategoriesList');
    const subList = document.getElementById('subCategoriesList');
    const subHeader = document.getElementById('subCategoriesHeader');
    const subForm = document.getElementById('addSubCatForm');
    if (!rootList || !subList) return;

    rootList.innerHTML = '';
    allRootCategories.forEach(c => {
        if (c.name && c.name.trim().toLowerCase() === 'подотчет') return;
        const isSelected = c.id === selectedRootCatId;
        const isLocked = usedCatIdsSet.has(c.id);

        const row = document.createElement('div');
        row.style.cssText = 'display:flex; justify-content:space-between; align-items:center; gap:6px; padding:7px 10px; border-radius:6px; cursor:pointer;' +
            'background:' + (isSelected ? '#eff6ff' : '#fff') + '; border:1px solid ' + (isSelected ? '#2563eb' : '#cbd5e1') + ';';
        row.onclick = () => {
            selectedRootCatId = c.id;
            renderTwoLevelCategoriesModal();
        };

        const title = document.createElement('span');
        title.style.cssText = 'font-weight:' + (isSelected ? '700' : '500') + '; color:#1e293b; font-size:13px;';
        title.textContent = c.name;
        row.appendChild(title);

        const actions = document.createElement('div');
        actions.style.cssText = 'display:flex; gap:4px; align-items:center;';
        actions.onclick = (e) => e.stopPropagation();

        if (isLocked) {
            actions.innerHTML = '<span title="Используется в операциях" style="font-size:12px;">🔒</span>';
        } else {
            const btnEdit = document.createElement('button');
            btnEdit.type = 'button';
            btnEdit.textContent = '✎';
            btnEdit.style.cssText = 'background:none; border:none; cursor:pointer; color:#475569;';
            btnEdit.onclick = () => renameCatOrSub(c.id, c.name);

            const btnDel = document.createElement('button');
            btnDel.type = 'button';
            btnDel.textContent = '✕';
            btnDel.style.cssText = 'background:none; border:none; cursor:pointer; color:#dc2626;';
            btnDel.onclick = () => deleteCatOrSub(c.id);

            actions.appendChild(btnEdit);
            actions.appendChild(btnDel);
        }
        row.appendChild(actions);
        rootList.appendChild(row);
    });

    const activeRoot = allRootCategories.find(c => c.id === selectedRootCatId);
    if (!activeRoot) {
        subHeader.textContent = '2. Подкатегории';
        subForm.style.display = 'none';
        subList.innerHTML = '<div style="color:#94a3b8; font-size:13px; text-align:center; padding:20px;">Выберите категорию слева</div>';
        return;
    }

    subHeader.textContent = '2. Подкатегории для: «' + activeRoot.name + '»';
    subForm.style.display = 'flex';
    const subs = allSubCategories.filter(s => s.parentId === activeRoot.id);

    if (!subs.length) {
        subList.innerHTML = '<div style="color:#94a3b8; font-size:13px; text-align:center; padding:16px;">Подкатегорий пока нет</div>';
        return;
    }

    subList.innerHTML = '';
    const otherRoots = allRootCategories.filter(r =>
        r.id !== activeRoot.id && (!r.name || r.name.trim().toLowerCase() !== 'подотчет')
    );

    subs.forEach(s => {
        const isLocked = usedCatIdsSet.has(s.id);
        const card = document.createElement('div');
        card.style.cssText = 'background:#fff; border:1px solid #cbd5e1; border-radius:6px; padding:7px 10px; display:flex; flex-direction:column; gap:6px;';

        const topRow = document.createElement('div');
        topRow.style.cssText = 'display:flex; justify-content:space-between; align-items:center; gap:6px;';

        const title = document.createElement('span');
        title.style.cssText = 'font-weight:600; color:#1e293b; font-size:13px;';
        title.textContent = s.name;
        topRow.appendChild(title);

        const actions = document.createElement('div');
        actions.style.cssText = 'display:flex; gap:4px; align-items:center;';
        if (isLocked) {
            actions.innerHTML = '<span title="Используется в операциях" style="font-size:12px;">🔒</span>';
        } else {
            const btnEdit = document.createElement('button');
            btnEdit.type = 'button';
            btnEdit.textContent = '✎';
            btnEdit.style.cssText = 'background:none; border:none; cursor:pointer; color:#475569;';
            btnEdit.onclick = () => renameCatOrSub(s.id, s.name);

            const btnDel = document.createElement('button');
            btnDel.type = 'button';
            btnDel.textContent = '✕';
            btnDel.style.cssText = 'background:none; border:none; cursor:pointer; color:#dc2626;';
            btnDel.onclick = () => deleteCatOrSub(s.id);

            actions.appendChild(btnEdit);
            actions.appendChild(btnDel);
        }
        topRow.appendChild(actions);
        card.appendChild(topRow);

        if (otherRoots.length) {
            const moveSel = document.createElement('select');
            moveSel.style.cssText = 'font-size:11.5px; padding:3px 6px; margin:0; background:#f8fafc; color:#334155;';
            moveSel.onchange = () => moveSubCategory(s.id, moveSel.value);

            const placeholder = document.createElement('option');
            placeholder.value = '';
            placeholder.textContent = '⇄ Перенести в другую категорию (текущий год)...';
            moveSel.appendChild(placeholder);

            otherRoots.forEach(r => {
                const opt = document.createElement('option');
                opt.value = r.id;
                opt.textContent = '↳ В «' + r.name + '»';
                moveSel.appendChild(opt);
            });
            card.appendChild(moveSel);
        }

        subList.appendChild(card);
    });
}
// ==================== ДВУХУРОВНЕВЫЙ СПРАВОЧНИК КАТЕГОРИЙ И ПОДКАТЕГОРИЙ ПРИХОДОВ ====================

function onIncomeCategoryChange(categoryId) {
    filterIncomeSubCategorySelect('incomeSubCategorySelect', categoryId, '');
}

function onEditIncomeCategoryChange(categoryId, presetSubCatId = '') {
    filterIncomeSubCategorySelect('editIncomeSubCat', categoryId, presetSubCatId);
}

function filterIncomeSubCategorySelect(selectId, parentId, selectedSubId) {
    const subSelect = document.getElementById(selectId);
    if (!subSelect) return;

    const pid = Number(parentId);
    const matching = pid ? allIncomeSubCategories.filter(s => s.parentId === pid) : [];

    subSelect.innerHTML = '';
    const emptyOpt = document.createElement('option');
    emptyOpt.value = '';
    emptyOpt.textContent = matching.length ? '— Без подкатегории —' : '— Подкатегорий нет —';
    subSelect.appendChild(emptyOpt);

    matching.forEach(s => {
        const opt = document.createElement('option');
        opt.value = s.id;
        opt.dataset.parentId = s.parentId;
        opt.textContent = s.name;
        subSelect.appendChild(opt);
    });

    subSelect.value = selectedSubId ? String(selectedSubId) : '';
}

function openIncomeCategoriesManageModal(preselectParentId) {
    if (preselectParentId) {
        const pid = Number(preselectParentId);
        const exists = allRootIncomeCategories.some(c => c.id === pid);
        selectedRootIncomeCatId = exists ? pid : (allRootIncomeCategories.length ? allRootIncomeCategories[0].id : null);
    } else if (!selectedRootIncomeCatId && allRootIncomeCategories.length) {
        selectedRootIncomeCatId = allRootIncomeCategories[0].id;
    }

    const alertBox = document.getElementById('incomeCategoriesModalAlert');
    if (alertBox) alertBox.style.display = 'none';

    renderTwoLevelIncomeCategoriesModal();
    document.getElementById('incomeCategoriesManageModal').style.display = 'flex';
}

function showIncomeCatModalAlert(msg, isError) {
    const box = document.getElementById('incomeCategoriesModalAlert');
    if (!box) return;
    box.style.display = 'block';
    box.style.background = isError ? '#fee2e2' : '#dcfce7';
    box.style.color = isError ? '#b91c1c' : '#15803d';
    box.style.border = isError ? '1px solid #f87171' : '1px solid #4ade80';
    box.textContent = (isError ? '❌ ' : '✅ ') + msg;
}

async function sendIncomeCategoryApi(url, formData) {
    const csrfInput = document.querySelector('input[name="_csrf"]');
    const headers = csrfInput ? { 'X-CSRF-TOKEN': csrfInput.value } : {};
    try {
        const resp = await fetch(url, { method: 'POST', headers, body: formData });
        const data = await resp.json();
        if (!resp.ok) {
            showIncomeCatModalAlert(data.error || 'Ошибка операции', true);
            return false;
        }
        allRootIncomeCategories = data.categories || [];
        allIncomeSubCategories = data.subCategories || [];
        usedIncomeCatIdsSet = new Set(data.usedIds || []);
        showIncomeCatModalAlert(data.message, false);
        refreshPageIncomeCategorySelects();
        renderTwoLevelIncomeCategoriesModal();
        return true;
    } catch (e) {
        showIncomeCatModalAlert('Ошибка соединения с сервером', true);
        return false;
    }
}

async function submitAddIncomeCategoryOrSub(event, isSub) {
    event.preventDefault();
    const input = document.getElementById(isSub ? 'newIncomeSubCatName' : 'newRootIncomeCatName');
    const fd = new FormData();
    fd.append('name', input.value);
    if (isSub && selectedRootIncomeCatId) fd.append('parentId', selectedRootIncomeCatId);
    if (await sendIncomeCategoryApi('/api/income-categories/add', fd)) {
        input.value = '';
    }
}

async function renameIncomeCatOrSub(id, oldName) {
    const newName = prompt('Новое название:', oldName);
    if (!newName || !newName.trim() || newName.trim() === oldName) return;
    const fd = new FormData();
    fd.append('name', newName.trim());
    await sendIncomeCategoryApi('/api/income-categories/edit/' + id, fd);
}

async function deleteIncomeCatOrSub(id) {
    if (!confirm('Удалить выбранную запись?')) return;
    await sendIncomeCategoryApi('/api/income-categories/delete/' + id, new FormData());
}

function refreshPageIncomeCategorySelects() {
    ['incomeCategorySelect', 'editIncomeCat'].forEach(selId => {
        const sel = document.getElementById(selId);
        if (!sel) return;
        const prev = sel.value;
        sel.innerHTML = '<option value="">— Не указан —</option>';
        allRootIncomeCategories.forEach(c => {
            const opt = document.createElement('option');
            opt.value = c.id;
            opt.textContent = c.name;
            sel.appendChild(opt);
        });
        if (prev) sel.value = prev;
    });
    const mainCat = document.getElementById('incomeCategorySelect');
    if (mainCat) onIncomeCategoryChange(mainCat.value);
}

function renderTwoLevelIncomeCategoriesModal() {
    const rootList = document.getElementById('rootIncomeCategoriesList');
    const subList = document.getElementById('incomeSubCategoriesList');
    const subHeader = document.getElementById('incomeSubCategoriesHeader');
    const subForm = document.getElementById('addIncomeSubCatForm');
    if (!rootList || !subList) return;

    rootList.innerHTML = '';
    allRootIncomeCategories.forEach(c => {
        const isSelected = c.id === selectedRootIncomeCatId;
        const isLocked = usedIncomeCatIdsSet.has(c.id);

        const row = document.createElement('div');
        row.style.cssText = 'display:flex; justify-content:space-between; align-items:center; gap:6px; padding:7px 10px; border-radius:6px; cursor:pointer;' +
            'background:' + (isSelected ? '#f0fdf4' : '#fff') + '; border:1px solid ' + (isSelected ? '#16a34a' : '#cbd5e1') + ';';
        row.onclick = () => {
            selectedRootIncomeCatId = c.id;
            renderTwoLevelIncomeCategoriesModal();
        };

        const title = document.createElement('span');
        title.style.cssText = 'font-weight:' + (isSelected ? '700' : '500') + '; color:#1e293b; font-size:13px;';
        title.textContent = c.name;
        row.appendChild(title);

        const actions = document.createElement('div');
        actions.style.cssText = 'display:flex; gap:4px; align-items:center;';
        actions.onclick = (e) => e.stopPropagation();

        if (isLocked) {
            actions.innerHTML = '<span title="Используется в операциях" style="font-size:12px;">🔒</span>';
        } else {
            const btnEdit = document.createElement('button');
            btnEdit.type = 'button';
            btnEdit.textContent = '✎';
            btnEdit.style.cssText = 'background:none; border:none; cursor:pointer; color:#475569;';
            btnEdit.onclick = () => renameIncomeCatOrSub(c.id, c.name);

            const btnDel = document.createElement('button');
            btnDel.type = 'button';
            btnDel.textContent = '✕';
            btnDel.style.cssText = 'background:none; border:none; cursor:pointer; color:#dc2626;';
            btnDel.onclick = () => deleteIncomeCatOrSub(c.id);

            actions.appendChild(btnEdit);
            actions.appendChild(btnDel);
        }
        row.appendChild(actions);
        rootList.appendChild(row);
    });

    const activeRoot = allRootIncomeCategories.find(c => c.id === selectedRootIncomeCatId);
    if (!activeRoot) {
        subHeader.textContent = '2. Подкатегории прихода';
        subForm.style.display = 'none';
        subList.innerHTML = '<div style="color:#94a3b8; font-size:13px; text-align:center; padding:20px;">Выберите категорию слева</div>';
        return;
    }

    subHeader.textContent = '2. Подкатегории для: «' + activeRoot.name + '»';
    subForm.style.display = 'flex';
    const subs = allIncomeSubCategories.filter(s => s.parentId === activeRoot.id);

    if (!subs.length) {
        subList.innerHTML = '<div style="color:#94a3b8; font-size:13px; text-align:center; padding:16px;">Подкатегорий пока нет</div>';
        return;
    }

    subList.innerHTML = '';
    subs.forEach(s => {
        const isLocked = usedIncomeCatIdsSet.has(s.id);
        const card = document.createElement('div');
        card.style.cssText = 'background:#fff; border:1px solid #cbd5e1; border-radius:6px; padding:7px 10px; display:flex; justify-content:space-between; align-items:center; gap:6px;';

        const title = document.createElement('span');
        title.style.cssText = 'font-weight:600; color:#1e293b; font-size:13px;';
        title.textContent = s.name;
        card.appendChild(title);

        const actions = document.createElement('div');
        actions.style.cssText = 'display:flex; gap:4px; align-items:center;';
        if (isLocked) {
            actions.innerHTML = '<span title="Используется в операциях" style="font-size:12px;">🔒</span>';
        } else {
            const btnEdit = document.createElement('button');
            btnEdit.type = 'button';
            btnEdit.textContent = '✎';
            btnEdit.style.cssText = 'background:none; border:none; cursor:pointer; color:#475569;';
            btnEdit.onclick = () => renameIncomeCatOrSub(s.id, s.name);

            const btnDel = document.createElement('button');
            btnDel.type = 'button';
            btnDel.textContent = '✕';
            btnDel.style.cssText = 'background:none; border:none; cursor:pointer; color:#dc2626;';
            btnDel.onclick = () => deleteIncomeCatOrSub(s.id);

            actions.appendChild(btnEdit);
            actions.appendChild(btnDel);
        }
        card.appendChild(actions);
        subList.appendChild(card);
    });
}
