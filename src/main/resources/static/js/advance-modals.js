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
    const advEditProject = document.getElementById('advEditProject');
    if (advEditProject) {
        advEditProject.value = btn.dataset.project || '';
    }
    document.getElementById('advEditAmount').value = btn.dataset.amount;
    document.getElementById('advEditDate').value = btn.dataset.date;
    document.getElementById('advEditComment').value = btn.dataset.comment;
    document.getElementById('advanceEditModal').style.display = 'flex';
}
