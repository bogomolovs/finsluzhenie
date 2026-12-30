package ru.finsluzhenie.service;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.finsluzhenie.config.ServiceTools;
import ru.finsluzhenie.model.ExpenseCategory;
import ru.finsluzhenie.model.IncomeCategory;
import ru.finsluzhenie.model.PaymentMethod;
import ru.finsluzhenie.model.Transaction;
import ru.finsluzhenie.repository.ExpenseCategoryRepository;
import ru.finsluzhenie.repository.IncomeCategoryRepository;
import ru.finsluzhenie.repository.TransactionRepository;
import ru.finsluzhenie.model.Project;
import ru.finsluzhenie.repository.ProjectRepository;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;


/**
 * Центральный сервис бизнес-логики управления финансовыми операциями и подотчётными суммами.
 * <p>
 * Отвечает за:
 * <ul>
 *   <li>Постраничную выборку, фильтрацию по диапазону дат и хронологическую сортировку журнала операций;</li>
 *   <li>Агрегированный расчёт текущих остатков денежных средств (Наличные / Безналичные / Итого) на уровне БД;</li>
 *   <li>Формирование метаданных журнала (индикаторы закрытых подотчётов, используемые справочники);</li>
 *   <li>Регистрацию, редактирование и удаление приходов и расходов с контролем закрытых периодов;</li>
 *   <li>Ведение подотчётных средств (выдача, детализация чеков, редактирование и удаление позиций);</li>
 *   <li>Строгую обработку ошибок с обязательной записью в персональный аудит-лог {@link ServiceTools}.</li>
 * </ul>
 */
@Service
public class TransactionService {

    /**
     * DTO-структура для передачи текущих остатков по счетам на главную страницу.
     *
     * @param cash    остаток наличных средств в кассе
     * @param nonCash остаток безналичных средств на расчётном счёте
     * @param total   общий совокупный остаток (наличные + безналичные)
     */
    public record BalanceSummary(BigDecimal cash, BigDecimal nonCash, BigDecimal total) {}

    /**
     * DTO-структура служебных множеств для отображения индикаторов и блокировок в интерфейсе журнала.
     *
     * @param advancesWithChildren   идентификаторы подотчётов, содержащих хотя бы один вложенный чек
     * @param closedAdvances         идентификаторы полностью закрытых подотчётов (расход равен выданной сумме)
     * @param usedExpenseCategoryIds идентификаторы категорий расходов, привязанных к операциям
     * @param usedIncomeCategoryIds  идентификаторы категорий приходов, привязанных к операциям
     */
    public record AdvanceMeta(Set<Long> advancesWithChildren,
                              Set<Long> closedAdvances,
                              Set<Long> usedExpenseCategoryIds,
                              Set<Long> usedIncomeCategoryIds,
                              Set<Long> usedProjectIds) {}

    /**
     * DTO-структура для отображения карточки детализации конкретного подотчёта.
     *
     * @param parent    родительская операция выдачи средств в подотчёт
     * @param children  список вложенных чеков / позиций расхода, отсортированный по дате
     * @param spent     сумма фактически израсходованных средств по прикреплённым чекам
     * @param remaining неизрасходованный остаток подотчётных средств (выдано минус потрачено)
     */
    public record AdvanceDetailsDto(Transaction parent,
                                    List<Transaction> children,
                                    BigDecimal spent,
                                    BigDecimal remaining) {}

    // Репозиторий финансовых транзакций
    private final TransactionRepository transactionRepo;
    // Репозиторий категорий расходов
    private final ExpenseCategoryRepository expenseCategoryRepo;
    // Репозиторий категорий приходов
    private final IncomeCategoryRepository incomeCategoryRepo;
    // Сервис проверки закрытого расчётного периода и запрета операций будущим числом
    private final PeriodLockService periodLockService;
    // Сервис персонального аудит-логирования действий и ошибок
    private final ServiceTools serviceTools;
    private final ProjectRepository projectRepo;

    /**
     * Конструктор внедрения зависимостей сервиса транзакций.
     *
     * @param transactionRepo     репозиторий финансовых операций
     * @param expenseCategoryRepo репозиторий категорий расходов
     * @param incomeCategoryRepo  репозиторий категорий приходов
     * @param periodLockService   сервис контроля закрытия периодов
     * @param serviceTools        инструмент персонального аудит-логирования
     */
    public TransactionService(TransactionRepository transactionRepo,
                              ExpenseCategoryRepository expenseCategoryRepo,
                              IncomeCategoryRepository incomeCategoryRepo,
                              PeriodLockService periodLockService,
                              ServiceTools serviceTools,
                              ProjectRepository projectRepo
                              ) {
        this.transactionRepo = transactionRepo;
        this.expenseCategoryRepo = expenseCategoryRepo;
        this.incomeCategoryRepo = incomeCategoryRepo;
        this.periodLockService = periodLockService;
        this.serviceTools = serviceTools;
        this.projectRepo = projectRepo;
    }

    /**
     * Возвращает страницу основного журнала операций с учётом фильтра по датам и направления сортировки.
     * В выборку попадают только корневые операции ({@code parentTransaction IS NULL}).
     * Начальный остаток ({@code openingBalance = true}) при сортировке всегда считается самой первой записью дня.
     *
     * @param page     номер запрашиваемой страницы (начиная с 0)
     * @param fromDate начальная дата фильтра (включительно), может быть {@code null}
     * @param toDate   конечная дата фильтра (включительно), может быть {@code null}
     * @param asc      направление сортировки: {@code true} — от старых к новым, {@code false} — от новых к старым
     * @return объект страницы {@link Page} с транзакциями и метаданными пагинации
     */
    public Page<Transaction> getJournalPage(int page, LocalDate fromDate, LocalDate toDate, boolean asc) {
        int safePage = Math.max(0, page);
        // Формируем правило сортировки с приоритетом начального остатка в рамках одного дня
        Sort sort = asc
                ? Sort.by(Sort.Order.asc("date"), Sort.Order.desc("openingBalance"), Sort.Order.asc("id"))
                : Sort.by(Sort.Order.desc("date"), Sort.Order.asc("openingBalance"), Sort.Order.desc("id"));
        Pageable pageable = PageRequest.of(safePage, 20, sort);

        if (fromDate != null && toDate != null) {
            return transactionRepo.findByParentTransactionIsNullAndDateBetween(fromDate, toDate, pageable);
        } else if (fromDate != null) {
            return transactionRepo.findByParentTransactionIsNullAndDateGreaterThanEqual(fromDate, pageable);
        } else if (toDate != null) {
            return transactionRepo.findByParentTransactionIsNullAndDateLessThanEqual(toDate, pageable);
        } else {
            return transactionRepo.findByParentTransactionIsNull(pageable);
        }
    }
    /**
     * Рассчитывает фактические остатки наличных и безналичных средств на уровне базы данных
     * за период с начала текущего года (1 января) по дату {@code asOfDate} включительно.
     *
     * @param asOfDate дата, на которую рассчитываются остатки (если {@code null}, используется текущая дата)
     * @return сводка остатков {@link BalanceSummary} (Наличные, Безналичные, Итого)
     */
    public BalanceSummary calculateCurrentBalances(LocalDate asOfDate) {
        LocalDate effectiveEnd = (asOfDate != null) ? asOfDate : LocalDate.now();
        LocalDate yearStart = LocalDate.of(effectiveEnd.getYear(), 1, 1);

        // Выполняем агрегирующий SQL-запрос в БД вместо загрузки всех записей в память Java
        List<Object[]> rows = transactionRepo.calculateBalancesBetween(
                yearStart, effectiveEnd, PaymentMethod.CASH, PaymentMethod.NON_CASH
        );

        BigDecimal cash = BigDecimal.ZERO;
        BigDecimal nonCash = BigDecimal.ZERO;

        if (rows != null && !rows.isEmpty() && rows.get(0) != null) {
            Object[] row = rows.get(0);
            cash = row[0] != null ? new BigDecimal(row[0].toString()) : BigDecimal.ZERO;
            nonCash = row[1] != null ? new BigDecimal(row[1].toString()) : BigDecimal.ZERO;
        }

        return new BalanceSummary(cash, nonCash, cash.add(nonCash));
    }

    /**
     * Собирает служебные множества для интерфейса журнала через оптимизированные запросы к БД:
     * <ul>
     *   <li>Подотчёты, имеющие дочерние чеки (для блокировки прямого удаления в таблице);</li>
     *   <li>Полностью закрытые подотчёты, где сумма вложенных чеков равна выданной сумме;</li>
     *   <li>Используемые категории приходов и расходов (для защиты от удаления в справочниках).</li>
     * </ul>
     *
     * @return объект {@link AdvanceMeta} с заполненными множествами идентификаторов
     */
    public AdvanceMeta getJournalMetadata() {
        Set<Long> advancesWithChildren = transactionRepo.findAdvanceIdsWithChildren();

        // Собираем карту сумм потраченных средств по каждому родительскому подотчёту
        Map<Long, BigDecimal> spentByAdvance = new HashMap<>();
        for (Object[] row : transactionRepo.sumSpentByAdvance()) {
            Long parentId = ((Number) row[0]).longValue();
            BigDecimal spent = row[1] != null ? new BigDecimal(row[1].toString()) : BigDecimal.ZERO;
            spentByAdvance.put(parentId, spent);
        }

        // Определяем закрытые подотчёты (выданная сумма полностью закрыта чеками)
        Set<Long> closedAdvances = new HashSet<>();
        if (!advancesWithChildren.isEmpty()) {
            for (Transaction parent : transactionRepo.findAllById(advancesWithChildren)) {
                if (!parent.isIncome()
                        && parent.getExpenseCategory() != null
                        && "Подотчет".equalsIgnoreCase(parent.getExpenseCategory().getName().trim())) {
                    BigDecimal spent = spentByAdvance.getOrDefault(parent.getId(), BigDecimal.ZERO);
                    if (spent.compareTo(parent.getAmount()) == 0) {
                        closedAdvances.add(parent.getId());
                    }
                }
            }
        }

        // Защищаем от удаления родительские категории (1-й уровень), если в операциях используются их подкатегории
        Set<Long> usedExpenseCategoryIds = new HashSet<>(transactionRepo.findAllUsedExpenseCategoryIds());
        for (ExpenseCategory sub : expenseCategoryRepo.findByParentIsNotNullAndActiveTrueOrderByNameAsc()) {
            if (usedExpenseCategoryIds.contains(sub.getId()) && sub.getParent() != null) {
                usedExpenseCategoryIds.add(sub.getParent().getId());
            }
        }

        Set<Long> usedProjectIds = transactionRepo.findUsedProjectIds();
        Set<Long> usedIncomeCategoryIds = new HashSet<>(transactionRepo.findAllUsedIncomeCategoryIds());

        for (IncomeCategory sub : incomeCategoryRepo.findByParentIsNotNullAndActiveTrueOrderByNameAsc()) {
            if (usedIncomeCategoryIds.contains(sub.getId()) && sub.getParent() != null) {
                usedIncomeCategoryIds.add(sub.getParent().getId());
            }
        }


        return new AdvanceMeta(advancesWithChildren, closedAdvances, usedExpenseCategoryIds, usedIncomeCategoryIds, usedProjectIds);
    }

    /**
     * Регистрирует новую приходную операцию после проверки разрешённости даты и корректности суммы.
     *
     * @param paymentMethod    счёт зачисления (Наличные / Безналичные)
     * @param amount           сумма прихода (должна быть строго больше нуля)
     * @param date             дата операции (если {@code null}, подставляется текущая дата)
     * @param incomeCategoryId необязательный идентификатор категории прихода
     * @param comment          необязательное текстовое примечание к операции
     * @return фактическая дата, с которой операция была сохранена в БД
     * @throws IllegalArgumentException если дата в будущем, период закрыт, сумма некорректна или категория не найдена
     */
    @Transactional
    public LocalDate addIncome(PaymentMethod paymentMethod, BigDecimal amount, LocalDate date,
                               Long incomeCategoryId, String comment) {
        LocalDate effectiveDate = (date != null) ? date : LocalDate.now();
        periodLockService.validateDateAllowed(effectiveDate);

        if (amount == null || amount.compareTo(BigDecimal.ZERO) <= 0) {
            serviceTools.log("Ошибка добавления прихода: указана некорректная сумма (" + amount + ")");
            throw new IllegalArgumentException("Сумма прихода должна быть больше нуля.");
        }

        IncomeCategory incCat = null;
        if (incomeCategoryId != null) {
            incCat = incomeCategoryRepo.findById(incomeCategoryId)
                    .orElseThrow(() -> {
                        serviceTools.log("Ошибка добавления прихода: тип прихода с ID=" + incomeCategoryId + " не найден.");
                        return new IllegalArgumentException("Выбранный тип прихода (ID=" + incomeCategoryId + ") не найден.");
                    });
        }

        Transaction t = new Transaction();
        t.setIncome(true);
        t.setPaymentMethod(paymentMethod);
        t.setAmount(amount);
        t.setDate(effectiveDate);
        t.setIncomeCategory(incCat);
        t.setComment(comment != null ? comment.trim() : "");
        transactionRepo.save(t);

        String catInfo = (incCat != null) ? ", тип: " + incCat.getName() : "";
        String commentInfo = !t.getComment().isEmpty() ? ", примечание: «" + t.getComment() + "»" : "";
        serviceTools.log("Добавлен приход ID=" + t.getId()
                + " от " + t.getDate()
                + ": " + t.getAmount() + " ₽ (" + paymentMethod.getTitle() + ")"
                + catInfo + commentInfo);

        return effectiveDate;
    }

    /**
     * Регистрирует новую расходную операцию после проверки разрешённости даты, суммы и категории.
     *
     * @param paymentMethod счёт списания (Наличные / Безналичные)
     * @param amount        сумма расхода (должна быть строго больше нуля)
     * @param date          дата операции (если {@code null}, подставляется текущая дата)
     * @param categoryId    идентификатор категории расходов
     * @param comment       необязательное текстовое примечание к операции
     * @return фактическая дата, с которой операция была сохранена в БД
     * @throws IllegalArgumentException если дата в будущем, период закрыт, сумма некорректна или категория не найдена
     */
    @Transactional
    public LocalDate addExpense(PaymentMethod paymentMethod, BigDecimal amount, LocalDate date,
                                Long categoryId, String comment, Long projectId) {

        LocalDate effectiveDate = (date != null) ? date : LocalDate.now();
        periodLockService.validateDateAllowed(effectiveDate);

        if (amount == null || amount.compareTo(BigDecimal.ZERO) <= 0) {
            serviceTools.log("Ошибка добавления расхода: указана некорректная сумма (" + amount + ")");
            throw new IllegalArgumentException("Сумма расхода должна быть больше нуля.");
        }

        ExpenseCategory category = null;
        if (categoryId != null) {
            category = expenseCategoryRepo.findById(categoryId)
                    .orElseThrow(() -> {
                        serviceTools.log("Ошибка добавления расхода: тип трат с ID=" + categoryId + " не найден.");
                        return new IllegalArgumentException("Выбранный тип трат (ID=" + categoryId + ") не найден.");
                    });
        }

        Project project = null;
        if (projectId != null) {
            project = projectRepo.findById(projectId)
                    .orElseThrow(() -> {
                        serviceTools.log("Ошибка добавления расхода: проект с ID=" + projectId + " не найден.");
                        return new IllegalArgumentException("Выбранный проект (ID=" + projectId + ") не найден.");
                    });
        }

        Transaction t = new Transaction();
        t.setIncome(false);
        t.setPaymentMethod(paymentMethod);
        t.setAmount(amount);
        t.setDate(effectiveDate);
        t.setExpenseCategory(category);
        t.setProject(project);
        t.setComment(comment != null ? comment.trim() : "");
        transactionRepo.save(t);

        String catInfo = (category != null) ? ", тип: " + category.getName() : "";
        String projInfo = (project != null) ? ", проект: «" + project.getName() + "»" : "";
        String commentInfo = !t.getComment().isEmpty() ? ", примечание: «" + t.getComment() + "»" : "";
        serviceTools.log("Добавлен расход ID=" + t.getId()
                + " от " + t.getDate()
                + ": " + t.getAmount() + " ₽ (" + paymentMethod.getTitle() + ")"
                + catInfo + projInfo + commentInfo);

        return effectiveDate;
    }
    /**
     * Редактирует существующую операцию (приход или расход) с проверкой закрытого периода,
     * синхронизацией счёта дочерних чеков подотчёта и записью детального лога «было → стало».
     *
     * @param id               уникальный идентификатор редактируемой операции
     * @param paymentMethod    новый счёт (Наличные / Безналичные)
     * @param amount           новая сумма операции
     * @param date             новая дата операции
     * @param categoryId       идентификатор категории расходов (актуально для расхода)
     * @param incomeCategoryId идентификатор категории приходов (актуально для прихода)
     * @param comment          новое текстовое примечание
     * @throws IllegalArgumentException если дата в будущем, сумма некорректна, период закрыт или запись не найдена
     */
    @Transactional
    public void editTransaction(Long id, PaymentMethod paymentMethod, BigDecimal amount, LocalDate date,
                                Long categoryId, Long incomeCategoryId, Long projectId, String comment) {
                if (date != null && date.isAfter(LocalDate.now())) {
            serviceTools.log("Ошибка редактирования операции ID=" + id + ": указана дата в будущем (" + date + ")");
            throw new IllegalArgumentException("Нельзя указывать дату в будущем!");
        }
        if (amount == null || amount.compareTo(BigDecimal.ZERO) <= 0) {
            serviceTools.log("Ошибка редактирования операции ID=" + id + ": указана некорректная сумма (" + amount + ")");
            throw new IllegalArgumentException("Сумма операции должна быть больше нуля.");
        }

        Transaction t = transactionRepo.findById(id)
                .orElseThrow(() -> {
                    serviceTools.log("Ошибка редактирования: операция с ID=" + id + " не найдена в базе данных.");
                    return new IllegalArgumentException("Операция с ID=" + id + " не найдена.");
                });

        // Проверяем, что ни старая, ни новая дата операции не попадают в закрытый расчётный период
        if (periodLockService.isDateLocked(t.getDate()) || (date != null && periodLockService.isDateLocked(date))) {
            serviceTools.log("Отказ в редактировании операции ID=" + id + ": период закрыт для изменений.");
            LocalDate lockedDate = periodLockService.isDateLocked(t.getDate()) ? t.getDate() : date;
            throw new IllegalArgumentException(periodLockService.getLockedMessage(lockedDate));
        }

        // Сохраняем старые значения полей для формирования истории изменений в логе
        String type = t.isIncome() ? "приход" : "расход";
        LocalDate oldDate = t.getDate();
        BigDecimal oldAmount = t.getAmount();
        String oldMethod = t.getPaymentMethod().getTitle();
        String oldCat = t.isIncome()
                ? (t.getIncomeCategory() != null ? t.getIncomeCategory().getName() : "—")
                : (t.getExpenseCategory() != null ? t.getExpenseCategory().getName() : "—");
        String oldProject = (!t.isIncome() && t.getProject() != null) ? t.getProject().getName() : "—";
        String oldComment = t.getComment() != null ? t.getComment() : "";

        // Обновляем реквизиты транзакции
        t.setPaymentMethod(paymentMethod);
        t.setAmount(amount);
        if (date != null) {
            t.setDate(date);
        }
        if (t.isIncome()) {
            IncomeCategory incCat = (incomeCategoryId != null)
                    ? incomeCategoryRepo.findById(incomeCategoryId)
                    .orElseThrow(() -> {
                        serviceTools.log("Ошибка редактирования прихода ID=" + id + ": тип прихода ID=" + incomeCategoryId + " не найден.");
                        return new IllegalArgumentException("Выбранный тип прихода (ID=" + incomeCategoryId + ") не найден.");
                    })
                    : null;
            t.setIncomeCategory(incCat);
            t.setProject(null);
        } else {
            ExpenseCategory expCat = (categoryId != null)
                    ? expenseCategoryRepo.findById(categoryId)
                    .orElseThrow(() -> {
                        serviceTools.log("Ошибка редактирования расхода ID=" + id + ": тип трат ID=" + categoryId + " не найден.");
                        return new IllegalArgumentException("Выбранный тип трат (ID=" + categoryId + ") не найден.");
                    })
                    : null;
            t.setExpenseCategory(expCat);

            Project project = (projectId != null)
                    ? projectRepo.findById(projectId)
                    .orElseThrow(() -> {
                        serviceTools.log("Ошибка редактирования расхода ID=" + id + ": проект ID=" + projectId + " не найден.");
                        return new IllegalArgumentException("Выбранный проект (ID=" + projectId + ") не найден.");
                    })
                    : null;
            t.setProject(project);
        }
        t.setComment(comment != null ? comment.trim() : "");
        transactionRepo.save(t);

        // Если это родительский подотчёт — синхронизируем счёт списания во всех вложенных чеках
        List<Transaction> children = transactionRepo.findByParentTransactionIdOrderByDateAscIdAsc(t.getId());
        if (!children.isEmpty()) {
            for (Transaction child : children) {
                child.setPaymentMethod(paymentMethod);
            }
            transactionRepo.saveAll(children);
        }

        // Формируем список изменённых полей для записи в аудит-лог
        List<String> changes = new ArrayList<>();
        if (!oldDate.equals(t.getDate())) changes.add("дата: " + oldDate + " → " + t.getDate());
        if (oldAmount.compareTo(t.getAmount()) != 0) changes.add("сумма: " + oldAmount + " → " + t.getAmount() + " ₽");
        if (!oldMethod.equals(t.getPaymentMethod().getTitle())) changes.add("счет: " + oldMethod + " → " + t.getPaymentMethod().getTitle());

        String newCat = t.isIncome()
                ? (t.getIncomeCategory() != null ? t.getIncomeCategory().getName() : "—")
                : (t.getExpenseCategory() != null ? t.getExpenseCategory().getName() : "—");
        if (!oldCat.equals(newCat)) changes.add("тип: «" + oldCat + "» → «" + newCat + "»");

        String newProject = (!t.isIncome() && t.getProject() != null) ? t.getProject().getName() : "—";
        if (!oldProject.equals(newProject)) changes.add("проект: «" + oldProject + "» → «" + newProject + "»");

        String newComment = t.getComment() != null ? t.getComment() : "";
        if (!oldComment.equals(newComment)) changes.add("примечание: «" + oldComment + "» → «" + newComment + "»");

        String diffText = changes.isEmpty() ? "без изменений полей" : String.join(", ", changes);
        serviceTools.log("Изменен " + type + " ID=" + id + " (" + diffText + ")");
    }

    /**
     * Удаляет операцию из журнала после проверки отсутствия вложенных чеков и открытости расчётного периода.
     *
     * @param id уникальный идентификатор удаляемой операции
     * @throws IllegalArgumentException если операция не найдена, имеет дочерние чеки или находится в закрытом периоде
     */
    @Transactional
    public void deleteTransaction(Long id) {
        Transaction t = transactionRepo.findById(id)
                .orElseThrow(() -> {
                    serviceTools.log("Ошибка удаления: операция с ID=" + id + " не найдена в базе данных.");
                    return new IllegalArgumentException("Операция с ID=" + id + " не найдена.");
                });

        if (!transactionRepo.findByParentTransactionIdOrderByDateAscIdAsc(id).isEmpty()) {
            serviceTools.log("Отказ в удалении подотчета ID=" + id + ": сначала необходимо удалить вложенные чеки.");
            throw new IllegalArgumentException("Нельзя удалить подотчет, пока в нем есть вложенные позиции расхода!");
        }

        if (periodLockService.isDateLocked(t.getDate())) {
            serviceTools.log("Отказ в удалении операции ID=" + id + ": период закрыт для изменений.");
            throw new IllegalArgumentException(periodLockService.getLockedMessage(t.getDate()));
        }

        String type = t.isIncome() ? "приход" : "расход";
        String catInfo = "";
        if (t.isIncome() && t.getIncomeCategory() != null) {
            catInfo = ", тип прихода: «" + t.getIncomeCategory().getName() + "»";
        } else if (!t.isIncome() && t.getExpenseCategory() != null) {
            catInfo = ", тип трат: «" + t.getExpenseCategory().getName() + "»";
        }
        String commentInfo = (t.getComment() != null && !t.getComment().isEmpty())
                ? ", примечание: «" + t.getComment() + "»" : "";

        transactionRepo.delete(t);
        serviceTools.log("Удален " + type + " ID=" + id
                + " от " + t.getDate()
                + ": " + t.getAmount() + " ₽ (" + t.getPaymentMethod().getTitle() + ")"
                + catInfo + commentInfo);
    }

    // ==================== ДЕТАЛИЗАЦИЯ ПОДОТЧЁТОВ ====================

    /**
     * Загружает карточку родительского подотчёта, список вложенных чеков и рассчитывает потраченную сумму и остаток.
     *
     * @param parentId уникальный идентификатор родительской операции выдачи в подотчёт
     * @return сводный объект {@link AdvanceDetailsDto}
     * @throws IllegalArgumentException если родительский подотчёт с указанным ID не найден
     */
    public AdvanceDetailsDto getAdvanceDetails(Long parentId) {
        Transaction parent = transactionRepo.findById(parentId)
                .orElseThrow(() -> {
                    serviceTools.log("Ошибка открытия подотчета: родительская операция с ID=" + parentId + " не найдена.");
                    return new IllegalArgumentException("Операция подотчета с ID=" + parentId + " не найдена.");
                });

        List<Transaction> children = transactionRepo.findByParentTransactionIdOrderByDateAscIdAsc(parentId);
        BigDecimal spent = children.stream().map(Transaction::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal remaining = parent.getAmount().subtract(spent);
        return new AdvanceDetailsDto(parent, children, spent, remaining);
    }

    /**
     * Добавляет новый чек / позицию расхода в указанный родительский подотчёт.
     *
     * @param parentId      идентификатор родительского подотчёта
     * @param paymentMethod счёт операции (если {@code null}, наследуется от родительского подотчёта)
     * @param amount        сумма чека (должна быть строго больше нуля)
     * @param date          дата чека
     * @param categoryId    идентификатор категории расходов
     * @param comment       примечание / наименование покупки
     * @throws IllegalArgumentException если подотчёт или категория не найдены, сумма некорректна, дата в будущем или период закрыт
     */
    @Transactional
    public void addAdvanceItem(
            Long parentId,
            PaymentMethod paymentMethod,
            BigDecimal amount,
            LocalDate date,
            Long categoryId,
            String comment,
            Long projectId) {

        Transaction parent = transactionRepo.findById(parentId)
                .orElseThrow(() -> {
                    serviceTools.log("Ошибка добавления позиции: родительский подотчет с ID=" + parentId + " не найден.");
                    return new IllegalArgumentException("Родительский подотчет с ID=" + parentId + " не найден.");
                });

        LocalDate effectiveDate = (date != null) ? date : LocalDate.now();
        if (effectiveDate.isAfter(LocalDate.now())) {
            serviceTools.log("Ошибка добавления позиции в подотчет ID=" + parentId + ": указана дата в будущем (" + effectiveDate + ")");
            throw new IllegalArgumentException("Нельзя указывать дату в будущем!");
        }
        if (periodLockService.isDateLocked(parent.getDate()) || periodLockService.isDateLocked(effectiveDate)) {
            serviceTools.log("Отказ в добавлении позиции в подотчет ID=" + parentId + ": период закрыт для изменений.");
            LocalDate lockedDate = periodLockService.isDateLocked(parent.getDate()) ? parent.getDate() : effectiveDate;
            throw new IllegalArgumentException(periodLockService.getLockedMessage(lockedDate));
        }
        if (amount == null || amount.compareTo(BigDecimal.ZERO) <= 0) {
            serviceTools.log("Ошибка добавления позиции в подотчет ID=" + parentId + ": указана некорректная сумма (" + amount + ")");
            throw new IllegalArgumentException("Сумма позиции подотчета должна быть больше нуля.");
        }

        ExpenseCategory category = null;
        if (categoryId != null) {
            category = expenseCategoryRepo.findById(categoryId)
                    .orElseThrow(() -> new IllegalArgumentException("Выбранный тип трат (ID=" + categoryId + ") не найден."));
        }

        Project project = null;
        if (projectId != null) {
            project = projectRepo.findById(projectId)
                    .orElseThrow(() -> new IllegalArgumentException("Выбранный проект (ID=" + projectId + ") не найден."));
        }

        Transaction child = new Transaction();
        child.setIncome(false);
        child.setPaymentMethod(parent.getPaymentMethod());
        child.setAmount(amount);
        child.setDate(effectiveDate);
        child.setExpenseCategory(category);
        child.setProject(project);
        child.setComment(comment != null ? comment.trim() : "");
        child.setParentTransaction(parent);
        transactionRepo.save(child);

        String catInfo = (category != null) ? ", тип: " + category.getName() : "";
        String projInfo = (project != null) ? ", проект: «" + project.getName() + "»" : "";
        String commentInfo = !child.getComment().isEmpty() ? ", примечание: «" + child.getComment() + "»" : "";
        serviceTools.log("Добавлена позиция ID=" + child.getId()
                + " в подотчет ID=" + parentId
                + " от " + child.getDate() + ": " + child.getAmount() + " ₽"
                + catInfo + projInfo + commentInfo);
    }

    /**
     * Редактирует вложенную позицию расхода внутри подотчёта и записывает изменения в персональный аудит-лог.
     *
     * @param parentId   идентификатор родительского подотчёта
     * @param childId    идентификатор редактируемой позиции расхода
     * @param amount     новая сумма позиции
     * @param date       новая дата позиции
     * @param categoryId идентификатор категории расходов
     * @param comment    новое текстовое примечание
     * @throws IllegalArgumentException если позиция не найдена, не принадлежит данному подотчёту, сумма/дата некорректны или период закрыт
     */
    @Transactional
    public void editAdvanceItem(Long parentId, Long childId, BigDecimal amount, LocalDate date,
                                Long categoryId, Long projectId, String comment) {
        if (date != null && date.isAfter(LocalDate.now())) {
            serviceTools.log("Ошибка редактирования позиции ID=" + childId + " подотчета ID=" + parentId + ": дата в будущем (" + date + ")");
            throw new IllegalArgumentException("Нельзя указывать дату в будущем!");
        }
        if (amount == null || amount.compareTo(BigDecimal.ZERO) <= 0) {
            serviceTools.log("Ошибка редактирования позиции ID=" + childId + " подотчета ID=" + parentId + ": некорректная сумма (" + amount + ")");
            throw new IllegalArgumentException("Сумма позиции подотчета должна быть больше нуля.");
        }

        Transaction child = transactionRepo.findById(childId)
                .orElseThrow(() -> {
                    serviceTools.log("Ошибка редактирования: позиция подотчета с ID=" + childId + " не найдена в базе данных.");
                    return new IllegalArgumentException("Позиция подотчета с ID=" + childId + " не найдена.");
                });

        if (child.getParentTransaction() == null || !child.getParentTransaction().getId().equals(parentId)) {
            serviceTools.log("Ошибка безопасности/целостности: позиция ID=" + childId + " не принадлежит подотчету ID=" + parentId);
            throw new IllegalArgumentException("Позиция ID=" + childId + " не принадлежит указанному подотчету.");
        }

        if (periodLockService.isDateLocked(child.getDate())
                || (date != null && periodLockService.isDateLocked(date))
                || periodLockService.isDateLocked(child.getParentTransaction().getDate())) {
            serviceTools.log("Отказ в редактировании позиции ID=" + childId + " подотчета ID=" + parentId + ": период закрыт.");
            LocalDate lockedDate = periodLockService.isDateLocked(child.getDate())
                    ? child.getDate()
                    : (date != null && periodLockService.isDateLocked(date) ? date : child.getParentTransaction().getDate());
            throw new IllegalArgumentException(periodLockService.getLockedMessage(lockedDate));
        }


        // Сохраняем прежние значения для формирования истории изменений
        LocalDate oldDate = child.getDate();
        BigDecimal oldAmount = child.getAmount();
        String oldCat = child.getExpenseCategory() != null ? child.getExpenseCategory().getName() : "—";
        String oldComment = child.getComment() != null ? child.getComment() : "";

        if (date != null) {
            child.setDate(date);
        }
        child.setAmount(amount);
        ExpenseCategory expCat = (categoryId != null)
                ? expenseCategoryRepo.findById(categoryId)
                .orElseThrow(() -> {
                    serviceTools.log("Ошибка редактирования позиции ID=" + childId + ": тип трат ID=" + categoryId + " не найден.");
                    return new IllegalArgumentException("Выбранный тип трат (ID=" + categoryId + ") не найден.");
                })
                : null;
        child.setExpenseCategory(expCat);
        child.setComment(comment != null ? comment.trim() : "");
        transactionRepo.save(child);

        // Формируем перечень изменённых реквизитов
        List<String> changes = new ArrayList<>();
        if (!oldDate.equals(child.getDate())) changes.add("дата: " + oldDate + " → " + child.getDate());
        if (oldAmount.compareTo(child.getAmount()) != 0) changes.add("сумма: " + oldAmount + " → " + child.getAmount() + " ₽");
        String newCat = child.getExpenseCategory() != null ? child.getExpenseCategory().getName() : "—";
        if (!oldCat.equals(newCat)) changes.add("тип: «" + oldCat + "» → «" + newCat + "»");
        String newComment = child.getComment() != null ? child.getComment() : "";
        if (!oldComment.equals(newComment)) changes.add("примечание: «" + oldComment + "» → «" + newComment + "»");

        String diffText = changes.isEmpty() ? "без изменений полей" : String.join(", ", changes);
        serviceTools.log("Изменена позиция подотчета ID=" + parentId + " (позиция ID=" + childId + "): " + diffText);
    }

    /**
     * Удаляет вложенную позицию расхода из подотчёта после проверки существования записи и открытости периода.
     *
     * @param parentId идентификатор родительского подотчёта
     * @param childId  идентификатор удаляемой позиции расхода
     * @throws IllegalArgumentException если позиция не найдена, не принадлежит подотчёту или период закрыт
     */
    @Transactional
    public void deleteAdvanceItem(Long parentId, Long childId) {
        Transaction child = transactionRepo.findById(childId)
                .orElseThrow(() -> {
                    serviceTools.log("Ошибка удаления: позиция подотчета с ID=" + childId + " не найдена в базе данных.");
                    return new IllegalArgumentException("Позиция подотчета с ID=" + childId + " не найдена.");
                });

        if (child.getParentTransaction() == null || !child.getParentTransaction().getId().equals(parentId)) {
            serviceTools.log("Ошибка безопасности/целостности при удалении: позиция ID=" + childId + " не принадлежит подотчету ID=" + parentId);
            throw new IllegalArgumentException("Позиция ID=" + childId + " не принадлежит указанному подотчету.");
        }

        if (periodLockService.isDateLocked(child.getDate())
                || periodLockService.isDateLocked(child.getParentTransaction().getDate())) {
            serviceTools.log("Отказ в удалении позиции ID=" + childId + " подотчета ID=" + parentId + ": период закрыт.");
            LocalDate lockedDate = periodLockService.isDateLocked(child.getDate())
                    ? child.getDate()
                    : child.getParentTransaction().getDate();
            throw new IllegalArgumentException(periodLockService.getLockedMessage(lockedDate));
        }


        String catInfo = (child.getExpenseCategory() != null) ? ", тип: " + child.getExpenseCategory().getName() : "";
        String commentInfo = (child.getComment() != null && !child.getComment().isEmpty())
                ? ", примечание: «" + child.getComment() + "»" : "";

        transactionRepo.delete(child);
        serviceTools.log("Удалена позиция из подотчета ID=" + parentId + " (позиция ID=" + childId + ")"
                + " от " + child.getDate() + ": " + child.getAmount() + " ₽" + catInfo + commentInfo);
    }
}
