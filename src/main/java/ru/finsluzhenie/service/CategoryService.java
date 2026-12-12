package ru.finsluzhenie.service;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.finsluzhenie.config.ServiceTools;
import ru.finsluzhenie.model.ExpenseCategory;
import ru.finsluzhenie.model.IncomeCategory;
import ru.finsluzhenie.repository.ExpenseCategoryRepository;
import ru.finsluzhenie.repository.IncomeCategoryRepository;
import ru.finsluzhenie.repository.ProjectRepository;
import ru.finsluzhenie.repository.TransactionRepository;
import ru.finsluzhenie.model.Project;

import java.util.List;
import java.util.Optional;

/**
 * Сервис управления справочниками категорий расходов (типов трат) и приходов (типов поступлений).
 * <p>
 * Основные задачи класса:
 * <ul>
 *   <li>Получение отсортированных списков активных категорий для выпадающих списков интерфейса;</li>
 *   <li>Создание новых категорий с проверкой на пустое имя и дубликаты без учёта регистра;</li>
 *   <li>Переименование существующих категорий с ведением аудит-лога изменений («было → стало»);</li>
 *   <li>Безопасное удаление категорий с защитой от удаления используемых статей учёта;</li>
 *   <li>Строгая валидация существования записей по ID с записью ошибок в персональный лог.</li>
 * </ul>
 */
@Service
public class CategoryService {

    // Репозиторий для работы с таблицей категорий расходов
    private final ExpenseCategoryRepository expenseCategoryRepo;
    // Репозиторий для работы с таблицей категорий поступлений
    private final IncomeCategoryRepository incomeCategoryRepo;
    // Репозиторий финансовых операций для проверки ссылочной целостности перед удалением категорий
    private final TransactionRepository transactionRepo;
    // Сервис персонального аудит-логирования действий и ошибок пользователя
    private final ServiceTools serviceTools;
    //
    private final ProjectRepository projectRepo;

    /**
     * Конструктор внедрения зависимостей сервисного слоя справочников.
     *
     * @param expenseCategoryRepo репозиторий категорий расходов
     * @param incomeCategoryRepo  репозиторий категорий приходов
     * @param transactionRepo     репозиторий транзакций
     * @param serviceTools        инструмент записи в персональный аудит-лог
     */
    public CategoryService(ExpenseCategoryRepository expenseCategoryRepo,
                           IncomeCategoryRepository incomeCategoryRepo,
                           TransactionRepository transactionRepo,
                           ServiceTools serviceTools,
                           ProjectRepository projectRepo) {
        this.expenseCategoryRepo = expenseCategoryRepo;
        this.incomeCategoryRepo = incomeCategoryRepo;
        this.transactionRepo = transactionRepo;
        this.serviceTools = serviceTools;
        this.projectRepo = projectRepo;
    }

    // ==================== ТИПЫ ТРАТ (КАТЕГОРИИ РАСХОДОВ) ====================

    /**
     * Возвращает список всех активных категорий расходов, отсортированный по названию в алфавитном порядке.
     *
     * @return список активных сущностей {@link ExpenseCategory}
     */
    public List<ExpenseCategory> getActiveExpenseCategories() {
        return expenseCategoryRepo.findByActiveTrueOrderByNameAsc();
    }

    /**
     * Возвращает список активных категорий расходов для детализации чеков внутри карточки подотчёта.
     * Исключает системную категорию «Подотчет», чтобы предотвратить вложение подотчёта в подотчёт.
     *
     * @return отфильтрованный список {@link ExpenseCategory} без категории «Подотчет»
     */
    public List<ExpenseCategory> getActiveExpenseCategoriesWithoutAdvance() {
        return expenseCategoryRepo.findByActiveTrueOrderByNameAsc().stream()
                .filter(c -> !"подотчет".equalsIgnoreCase(c.getName().trim()))
                .toList();
    }

    /**
     * Создаёт и сохраняет новый тип трат после проверки корректности и уникальности названия.
     *
     * @param name наименование новой категории расходов
     * @throws IllegalArgumentException если название пустое или категория с таким именем уже существует
     */
    @Transactional
    public void addExpenseCategory(String name) {
        String cleanName = name != null ? name.trim() : "";
        if (cleanName.isEmpty() || expenseCategoryRepo.existsByNameIgnoreCase(cleanName)) {
            serviceTools.log("Ошибка добавления типа трат: пустое название или дубликат «" + cleanName + "»");
            throw new IllegalArgumentException("Такой тип трат уже существует или название пустое.");
        }
        ExpenseCategory saved = expenseCategoryRepo.save(new ExpenseCategory(cleanName));
        serviceTools.log("Добавлен тип трат ID=" + saved.getId() + ": «" + cleanName + "»");
    }

    /**
     * Переименовывает существующую категорию расходов по её идентификатору и фиксирует изменение в логе.
     *
     * @param id   уникальный идентификатор категории расходов
     * @param name новое наименование категории
     * @throws IllegalArgumentException если название пустое или категория с указанным ID не найдена
     */
    @Transactional
    public void editExpenseCategory(Long id, String name) {
        String cleanName = name != null ? name.trim() : "";
        if (cleanName.isEmpty()) {
            serviceTools.log("Ошибка редактирования типа трат ID=" + id + ": передано пустое название");
            throw new IllegalArgumentException("Название не может быть пустым.");
        }
        ExpenseCategory cat = expenseCategoryRepo.findById(id)
                .orElseThrow(() -> {
                    serviceTools.log("Ошибка редактирования: тип трат с ID=" + id + " не найден в базе данных.");
                    return new IllegalArgumentException("Тип трат с ID=" + id + " не найден.");
                });

        String oldName = cat.getName();
        cat.setName(cleanName);
        expenseCategoryRepo.save(cat);

        if (!oldName.equals(cleanName)) {
            serviceTools.log("Переименован тип трат ID=" + id + ": «" + oldName + "» → «" + cleanName + "»");
        }
    }

    /**
     * Удаляет категорию расходов из справочника, если она существует и не используется ни в одной операции.
     *
     * @param id уникальный идентификатор удаляемой категории расходов
     * @throws IllegalArgumentException если категория используется в журнале или не найдена в БД
     */
    @Transactional
    public void deleteExpenseCategory(Long id) {
        if (transactionRepo.existsByExpenseCategoryId(id)) {
            serviceTools.log("Отказ в удалении типа трат ID=" + id + ": категория используется в журнале операций.");
            throw new IllegalArgumentException("Удалить нельзя: к этому типу трат уже привязаны записи в журнале!");
        }
        ExpenseCategory cat = expenseCategoryRepo.findById(id)
                .orElseThrow(() -> {
                    serviceTools.log("Ошибка удаления: тип трат с ID=" + id + " не найден в базе данных.");
                    return new IllegalArgumentException("Тип трат с ID=" + id + " не найден.");
                });

        expenseCategoryRepo.delete(cat);
        serviceTools.log("Удален тип трат ID=" + id + ": «" + cat.getName() + "»");
    }
    // ==================== ТИПЫ ПРИХОДА (КАТЕГОРИИ ПОСТУПЛЕНИЙ) ====================

    /**
     * Возвращает список всех активных категорий поступлений, отсортированный по алфавиту.
     *
     * @return список активных сущностей {@link IncomeCategory}
     */
    public List<IncomeCategory> getActiveIncomeCategories() {
        return incomeCategoryRepo.findByActiveTrueOrderByNameAsc();
    }

    /**
     * Создаёт и сохраняет новый тип прихода с проверкой на пустоту и дубликаты.
     *
     * @param name наименование новой категории поступлений
     * @throws IllegalArgumentException если название пустое или дублирует существующую категорию
     */
    @Transactional
    public void addIncomeCategory(String name) {
        String cleanName = name != null ? name.trim() : "";
        if (cleanName.isEmpty() || incomeCategoryRepo.existsByNameIgnoreCase(cleanName)) {
            serviceTools.log("Ошибка добавления типа прихода: пустое название или дубликат «" + cleanName + "»");
            throw new IllegalArgumentException("Такой тип прихода уже существует или название пустое.");
        }
        IncomeCategory saved = incomeCategoryRepo.save(new IncomeCategory(cleanName));
        serviceTools.log("Добавлен тип прихода ID=" + saved.getId() + ": «" + cleanName + "»");
    }

    /**
     * Переименовывает существующую категорию прихода и записывает изменение в аудит-лог.
     *
     * @param id   уникальный идентификатор категории прихода
     * @param name новое наименование категории
     * @throws IllegalArgumentException если название пустое, уже занято или категория с ID не найдена
     */
    @Transactional
    public void editIncomeCategory(Long id, String name) {
        String cleanName = name != null ? name.trim() : "";
        if (cleanName.isEmpty() || incomeCategoryRepo.existsByNameIgnoreCase(cleanName)) {
            serviceTools.log("Ошибка редактирования типа прихода ID=" + id + ": пустое название или дубликат «" + cleanName + "»");
            throw new IllegalArgumentException("Такой тип прихода уже существует или название пустое.");
        }
        IncomeCategory cat = incomeCategoryRepo.findById(id)
                .orElseThrow(() -> {
                    serviceTools.log("Ошибка редактирования: тип прихода с ID=" + id + " не найден в базе данных.");
                    return new IllegalArgumentException("Тип прихода с ID=" + id + " не найден.");
                });

        String oldName = cat.getName();
        cat.setName(cleanName);
        incomeCategoryRepo.save(cat);
        serviceTools.log("Переименован тип прихода ID=" + id + ": «" + oldName + "» → «" + cleanName + "»");
    }

    /**
     * Удаляет тип прихода из справочника, если он существует и не привязан к операциям журнала.
     *
     * @param id уникальный идентификатор удаляемой категории прихода
     * @throws IllegalArgumentException если категория используется в журнале или не найдена в БД
     */
    @Transactional
    public void deleteIncomeCategory(Long id) {
        if (transactionRepo.existsByIncomeCategoryId(id)) {
            serviceTools.log("Отказ в удалении типа прихода ID=" + id + ": категория используется в журнале операций.");
            throw new IllegalArgumentException("Удалить нельзя: к этому типу прихода уже привязаны записи в журнале!");
        }
        IncomeCategory cat = incomeCategoryRepo.findById(id)
                .orElseThrow(() -> {
                    serviceTools.log("Ошибка удаления: тип прихода с ID=" + id + " не найден в базе данных.");
                    return new IllegalArgumentException("Тип прихода с ID=" + id + " не найден.");
                });

        incomeCategoryRepo.delete(cat);
        serviceTools.log("Удален тип прихода ID=" + id + ": «" + cat.getName() + "»");
    }

    /**
     * Возвращает список активных проектов, отсортированный по названию.
     */
    public List<Project> getActiveProjects() {
        return projectRepo.findByActiveTrueOrderByNameAsc();
    }

    /**
     * Добавляет новый проект в справочник с проверкой уникальности названия.
     */
    @Transactional
    public void addProject(String name, String comment) {
        String cleanName = (name != null) ? name.trim() : "";
        if (cleanName.isEmpty()) {
            throw new IllegalArgumentException("Название проекта не может быть пустым!");
        }
        String cleanComment = (comment != null && !comment.trim().isEmpty()) ? comment.trim() : null;

        Optional<Project> existingOpt = projectRepo.findByNameIgnoreCase(cleanName);
        if (existingOpt.isPresent()) {
            Project existing = existingOpt.get();
            if (!existing.isActive()) {
                existing.setActive(true);
                existing.setComment(cleanComment);
                projectRepo.save(existing);
                serviceTools.log("Справочник проектов: восстановлен архивный проект «" + cleanName + "»");
                return;
            }
            throw new IllegalArgumentException("Проект с названием «" + cleanName + "» уже существует!");
        }

        projectRepo.save(new Project(cleanName, cleanComment));
        serviceTools.log("Справочник проектов: добавлен новый проект «" + cleanName + "»");
    }

    /**
     * Обновляет название и комментарий проекта (если к нему ещё не привязаны операции).
     */
    @Transactional
    public void editProject(Long id, String name, String comment) {
        Project project = projectRepo.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Проект не найден!"));
        if (transactionRepo.findUsedProjectIds().contains(id)) {
            throw new IllegalArgumentException("Нельзя изменить проект: к нему уже привязаны расходные операции!");
        }
        String cleanName = (name != null) ? name.trim() : "";
        if (cleanName.isEmpty()) {
            throw new IllegalArgumentException("Название проекта не может быть пустым!");
        }
        Optional<Project> duplicate = projectRepo.findByNameIgnoreCase(cleanName);
        if (duplicate.isPresent() && !duplicate.get().getId().equals(id)) {
            throw new IllegalArgumentException("Проект с названием «" + cleanName + "» уже существует!");
        }

        project.setName(cleanName);
        project.setComment(comment != null && !comment.trim().isEmpty() ? comment.trim() : null);
        projectRepo.save(project);
        serviceTools.log("Справочник проектов: обновлён проект ID=" + id + " («" + cleanName + "»)");
    }

    /**
     * Удаляет неиспользуемый проект из справочника.
     */
    @Transactional
    public void deleteProject(Long id) {
        Project project = projectRepo.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Проект не найден!"));
        if (transactionRepo.findUsedProjectIds().contains(id)) {
            throw new IllegalArgumentException("Нельзя удалить проект: к нему привязаны операции!");
        }
        projectRepo.delete(project);
        serviceTools.log("Справочник проектов: удалён проект «" + project.getName() + "»");
    }

}
