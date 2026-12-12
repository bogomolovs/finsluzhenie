/**
 * Скрипт управления справочником проектов через JSON (AJAX/fetch) без перезагрузки страницы.
 */

function showProjectsAlert(message, isError) {
    const alertBox = document.getElementById('projectsModalAlert');
    if (!alertBox) return;
    alertBox.style.display = 'block';
    alertBox.style.background = isError ? '#fee2e2' : '#dcfce7';
    alertBox.style.color = isError ? '#b91c1c' : '#15803d';
    alertBox.style.border = isError ? '1px solid #f87171' : '1px solid #4ade80';
    alertBox.textContent = (isError ? '❌ ' : '✅ ') + message;
}

function escapeHtmlProject(str) {
    if (!str) return '';
    return String(str)
        .replace(/&/g, '&amp;')
        .replace(/</g, '&lt;')
        .replace(/>/g, '&gt;')
        .replace(/"/g, '&quot;');
}

async function sendProjectJsonRequest(url, formData) {
    const csrfInput = document.querySelector('input[name="_csrf"]');
    const headers = csrfInput ? { 'X-CSRF-TOKEN': csrfInput.value } : {};

    try {
        const response = await fetch(url, {
            method: 'POST',
            headers: headers,
            body: formData
        });
        const data = await response.json();

        if (!response.ok) {
            showProjectsAlert(data.error || 'Ошибка выполнения операции', true);
            return false;
        }

        showProjectsAlert(data.message, false);
        refreshProjectSelects(data.projects || []);
        renderProjectsModalList(data.projects || [], new Set(data.usedProjectIds || []));
        return true;
    } catch (err) {
        showProjectsAlert('Ошибка соединения с сервером', true);
        return false;
    }
}

async function submitAddProject(event) {
    event.preventDefault();
    const form = event.target;
    const formData = new FormData(form);
    const ok = await sendProjectJsonRequest('/project/add', formData);
    if (ok) {
        form.reset();
    }
}

async function submitEditProject(event, id) {
    event.preventDefault();
    const formData = new FormData(event.target);
    await sendProjectJsonRequest('/project/edit/' + id, formData);
}

async function submitDeleteProject(id) {
    if (!confirm('Удалить этот проект?')) return;
    await sendProjectJsonRequest('/project/delete/' + id, new FormData());
}

/**
 * Обновляет все выпадающие списки выбора проекта на странице (в форме расхода и в окне редактирования).
 */
function refreshProjectSelects(projects) {
    document.querySelectorAll('select[name="projectId"]').forEach(select => {
        const currentVal = select.value;
        select.innerHTML = '<option value="">— Без проекта —</option>';
        projects.forEach(p => {
            const opt = document.createElement('option');
            opt.value = p.id;
            opt.textContent = p.name;
            if (p.comment) opt.title = p.comment;
            select.appendChild(opt);
        });
        select.value = currentVal;
    });
}

/**
 * Перерисовывает список проектов внутри модального окна #projectsModal.
 */
function renderProjectsModalList(projects, usedSet) {
    const container = document.getElementById('projectsListContainer');
    if (!container) return;

    if (!projects.length) {
        container.innerHTML = `
            <div style="text-align: center; color: #94a3b8; font-size: 13px; padding: 14px; background: #f8fafc; border-radius: 6px; border: 1px dashed #cbd5e1;">
                Список проектов пока пуст.
            </div>`;
        return;
    }

    container.innerHTML = projects.map(p => {
        const isUsed = usedSet.has(p.id);
        const safeName = escapeHtmlProject(p.name);
        const safeComment = escapeHtmlProject(p.comment);

        if (isUsed) {
            return `
                <div style="background: #f8fafc; border: 1px solid #e2e8f0; border-radius: 6px; padding: 10px;">
                    <div style="display: flex; justify-content: space-between; align-items: center; gap: 8px;">
                        <div>
                            <strong style="color: #1e293b; font-size: 13.5px;">${safeName}</strong>
                            ${safeComment ? `<div style="font-size: 12px; color: #64748b;">${safeComment}</div>` : ''}
                        </div>
                        <span title="Проект используется в операциях — изменение и удаление заблокированы"
                              style="color: #888; font-size: 15px; cursor: help;">🔒</span>
                    </div>
                </div>`;
        }

        return `
            <div style="background: #f8fafc; border: 1px solid #e2e8f0; border-radius: 6px; padding: 10px;">
                <form onsubmit="submitEditProject(event, ${p.id})"
                      style="display: flex; flex-direction: column; gap: 6px; margin-bottom: 0;">
                    <input type="text" name="name" value="${safeName}" required maxlength="150" style="font-weight: 600;">
                    <input type="text" name="comment" value="${safeComment}" placeholder="Комментарий" maxlength="255" style="font-size: 12.5px;">
                    <div style="display: flex; justify-content: flex-end; gap: 6px;">
                        <button type="submit" class="btn btn-sm btn-green">💾 Сохранить</button>
                        <button type="button" onclick="submitDeleteProject(${p.id})" class="btn btn-sm btn-del">✕ Удалить</button>
                    </div>
                </form>
            </div>`;
    }).join('');
}
