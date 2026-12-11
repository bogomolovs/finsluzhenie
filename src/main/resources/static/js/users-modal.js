/**
 * Скрипт управления учётными записями пользователей в модальном окне («ФинСлужение»).
 * <p>
 * Обеспечивает асинхронное (AJAX / Fetch API) взаимодействие с REST-контроллером {@code UserController}
 * без перезагрузки страницы и закрытия окна:
 * <ul>
 *   <li>Создание новых учётных записей с выбором роли доступа;</li>
 *   <li>Смену паролей существующих пользователей;</li>
 *   <li>Блокировку, разблокировку и удаление учётных записей;</li>
 *   <li>Динамическую перерисовку списка пользователей и статусных уведомлений из JSON-ответа сервера.</li>
 * </ul>
 * Доступно и подключается только для пользователей с ролью {@code CASHIER}.
 */
    /**
    * Извлекает CSRF-токен Spring Security из скрытого поля любой формы на странице.
    */
    function getCsrfToken() {
    const input = document.querySelector('input[name="_csrf"]');
    return input ? input.value : '';
}

    /**
    * Отображает уведомление об успехе или ошибке внутри модального окна пользователей.
    */
    function showUsersAlert(success, text) {
    const box = document.getElementById('usersModalAlert');
    box.style.display = 'block';
    box.style.background = success ? '#dcfce7' : '#fee2e2';
    box.style.color = success ? '#166534' : '#991b1b';
    box.style.border = success ? '1px solid #86efac' : '1px solid #fca5a5';
    box.textContent = text || (success ? 'Операция выполнена.' : 'Произошла ошибка.');
}

    /**
    * Экранирует спецсимволы HTML для безопасной вставки текста из JSON в DOM.
    */
    function escapeHtml(str) {
    return String(str)
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;');
}

    /**
    * Перерисовывает список пользователей внутри usersModal на основе JSON-массива.
    */
    function renderUsersList(users) {
    const container = document.getElementById('usersListContainer');
    container.innerHTML = users.map(u => `
            <div style="background:#f8fafc; border:1px solid #e2e8f0; border-radius:8px; padding:10px 12px; font-size:13px;">
                <div style="display:flex; justify-content:space-between; align-items:center; margin-bottom:8px;">
                    <div>
                        <strong style="color:#0f172a;">${escapeHtml(u.username)}</strong>
                        <span style="color:#64748b; font-size:12px;"> (${escapeHtml(u.roleTitle)})</span>
                    </div>
                    <span style="color:${u.enabled ? '#16a34a' : '#dc2626'}; font-weight:600; font-size:12px;">
                        ${u.enabled ? 'Активен' : 'Отключён'}
                    </span>
                </div>
                <div style="display:flex; gap:6px; align-items:center; flex-wrap:wrap;">
                    <form onsubmit="submitUserPassword(event, ${u.id})" style="display:flex; gap:4px; flex:1;">
                        <input type="password" name="newPassword" placeholder="Новый пароль" required minlength="6"
                               style="flex:1; min-width:100px; padding:5px 8px; border:1px solid #cbd5e1; border-radius:4px; font-size:12px; background:#fff;">
                        <button type="submit" style="background:#e2e8f0; color:#1e293b; border:none; border-radius:4px; padding:5px 10px; font-size:12px; font-weight:600; cursor:pointer;">Ключ</button>
                    </form>
                    <button type="button" onclick="submitUserToggle(${u.id})"
                            style="background:#fef3c7; color:#92400e; border:1px solid #fde68a; border-radius:4px; padding:5px 10px; font-size:12px; font-weight:600; cursor:pointer;">
                        ${u.enabled ? 'Блок' : 'Вкл'}
                    </button>
                    <button type="button" onclick="submitUserDelete(${u.id})"
                            style="background:#fee2e2; color:#b91c1c; border:1px solid #fecaca; border-radius:4px; padding:5px 10px; font-size:12px; font-weight:600; cursor:pointer;">✕</button>
                </div>
            </div>
        `).join('');
}
    /**
    * Общий обработчик отправки POST-запросов для управления пользователями.
    */
    async function sendUserAction(url, params) {
    const body = new URLSearchParams(params || {});
    body.append('_csrf', getCsrfToken());

    try {
    const resp = await fetch(url, {
    method: 'POST',
    headers: { 'Content-Type': 'application/x-www-form-urlencoded;charset=UTF-8' },
    body: body.toString()
});
    const data = await resp.json();
    showUsersAlert(Boolean(data.success), data.message);
    if (Array.isArray(data.users)) {
    renderUsersList(data.users);
}
    return Boolean(data.success);
} catch (err) {
    showUsersAlert(false, 'Ошибка связи с сервером при выполнении операции.');
    return false;
}
}

    /**
    * Добавление нового пользователя без перезагрузки страницы.
    */
    async function submitAddUser(event) {
    event.preventDefault();
    const form = event.target;
    const ok = await sendUserAction('/service/users/add', {
    username: form.username.value,
    password: form.password.value,
    role: form.role.value
});
    if (ok) {
    form.username.value = '';
    form.password.value = '';
    form.role.value = 'REPORTER';
}
}

    /**
    * Смена пароля выбранного пользователя без перезагрузки страницы.
    */
    async function submitUserPassword(event, userId) {
    event.preventDefault();
    const form = event.target;
    const ok = await sendUserAction(`/service/users/${userId}/password`, {
    newPassword: form.newPassword.value
});
    if (ok) {
    form.newPassword.value = '';
}
}

    /**
    * Блокировка или разблокировка пользователя без перезагрузки страницы.
    */
    async function submitUserToggle(userId) {
    await sendUserAction(`/service/users/${userId}/toggle`, {});
}

    /**
    * Удаление пользователя с подтверждением без перезагрузки страницы.
    */
    async function submitUserDelete(userId) {
    if (!confirm('Удалить пользователя?')) return;
    await sendUserAction(`/service/users/${userId}/delete`, {});
}
