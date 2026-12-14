package ru.finsluzhenie.service;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.finsluzhenie.model.BudgetGroup;
import ru.finsluzhenie.model.ExpenseCategory;
import ru.finsluzhenie.model.Transaction;
import ru.finsluzhenie.repository.BudgetGroupRepository;
import ru.finsluzhenie.repository.ExpenseCategoryRepository;
import ru.finsluzhenie.repository.TransactionRepository;
import ru.finsluzhenie.config.ServiceTools;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Сервис бизнес-логики модуля планирования и контроля годовых бюджетных лимитов («ФинСлужение»).
 * <p>
 * Отвечает за управление контрольными проекциями (#Д) в привязке к календарному году (#Б),
 * расчёт фактических расходов (#В) по выбранным категориям (#А) и сравнение с ориентиром (#Г).
 * Гарантирует отсутствие возврата {@code null} и подробное логирование всех операций и ошибок.
 */
@Service
public class BudgetService {

    private final BudgetGroupRepository budgetGroupRepo;
    private final ExpenseCategoryRepository expenseCategoryRepo;
    private final TransactionRepository transactionRepo;
    private final ServiceTools serviceTools;

    public BudgetService(BudgetGroupRepository budgetGroupRepo,
                         ExpenseCategoryRepository expenseCategoryRepo,
                         TransactionRepository transactionRepo,
                         ServiceTools serviceTools) {
        this.budgetGroupRepo = budgetGroupRepo;
        this.expenseCategoryRepo = expenseCategoryRepo;
        this.transactionRepo = transactionRepo;
        this.serviceTools = serviceTools;
    }

    /**
     * Объект передачи данных (DTO) для отображения карточки контрольной проекции (#Д) за год (#Б).
     *
     * @param id              идентификатор проекции в БД
     * @param year            календарный год (#Б)
     * @param name            название контрольной проекции (#Д)
     * @param limitAmount     годовой ориентир (#Г), принимаемый за 100%
     * @param spentAmount     фактически потраченная сумма (#В) за год
     * @param remainingAmount остаток лимита (&gt;= 0) или сумма перерасхода (&lt; 0)
     * @param percent         фактический процент освоения бюджета (может превышать 100%)
     * @param barWidthPercent ширина заполнения визуальной шкалы (ограничена диапазоном 0..100%)
     * @param statusColor     цветовой статус светофора: {@code "green"}, {@code "amber"} или {@code "red"}
     * @param categoryIds     неизменяемый набор ID категорий (#А), входящих в проекцию
     * @param categoryNames   список названий категорий (#А) в алфавитном порядке
     * @param byCategory      детализация расходов по каждой категории для кольцевой диаграммы
     * @param transactions    список фактических операций по проекции за год (от новых к старым)
     */
    public record BudgetGroupCardDto(
            Long id,
            int year,
            String name,
            BigDecimal limitAmount,
            BigDecimal spentAmount,
            BigDecimal remainingAmount,
            double percent,
            double barWidthPercent,
            String statusColor,
            Set<Long> categoryIds,
            List<String> categoryNames,
            Map<String, BigDecimal> byCategory,
            List<Transaction> transactions
    ) {}

    /**
     * Формирует список всех контрольных проекций с расчётом годового исполнения за указанный год.
     * В расчёт факта (#В) включаются только реальные расходы (прямые траты и расшифрованные чеки подотчёта).
     *
     * @param year календарный год (#Б)
     * @return неизменяемый или изменяемый список карточек (никогда не возвращает {@code null})
     */
    @Transactional(readOnly = true)
    public List<BudgetGroupCardDto> getYearBudgetCards(int year) {
        List<BudgetGroup> groups = budgetGroupRepo.findByYearOrderByIdAsc(year);
        if (groups == null || groups.isEmpty()) {
            return Collections.emptyList();
        }

        LocalDate start = LocalDate.of(year, 1, 1);
        LocalDate end = LocalDate.of(year, 12, 31);
        List<Transaction> yearTx = transactionRepo.findByDateBetweenOrderByDateAscIdAsc(start, end);

        // Фильтруем только реальные расходы за год (исключаем приходы, начальные остатки и «шапки» подотчётов)
        List<Transaction> actualExpenses = new ArrayList<>();
        if (yearTx != null) {
            for (Transaction t : yearTx) {
                if (t == null || t.isIncome() || t.isOpeningBalance() || t.getExpenseCategory() == null) {
                    continue;
                }
                String catName = (t.getExpenseCategory().getName() != null) ? t.getExpenseCategory().getName() : "";
                boolean isAdvanceParent = (t.getParentTransaction() == null)
                        && "Подотчет".equalsIgnoreCase(catName.trim());
                if (!isAdvanceParent) {
                    actualExpenses.add(t);
                }
            }
        }

        List<BudgetGroupCardDto> result = new ArrayList<>();
        for (BudgetGroup g : groups) {
            Set<ExpenseCategory> groupCats = (g.getCategories() != null) ? g.getCategories() : Collections.emptySet();

            Set<Long> catIds = groupCats.stream()
                    .map(ExpenseCategory::getId)
                    .filter(Objects::nonNull)
                    .collect(Collectors.toCollection(LinkedHashSet::new));

            List<String> catNames = groupCats.stream()
                    .map(ExpenseCategory::getName)
                    .filter(Objects::nonNull)
                    .toList();

            // Инициализируем карту категорий нулями, чтобы все выбранные статьи отображались в легенде
            Map<String, BigDecimal> byCat = new LinkedHashMap<>();
            for (ExpenseCategory c : groupCats) {
                if (c.getName() != null) {
                    byCat.put(c.getName(), BigDecimal.ZERO);
                }
            }

            BigDecimal spent = BigDecimal.ZERO;
            List<Transaction> groupTx = new ArrayList<>();

            for (Transaction t : actualExpenses) {
                Long cid = t.getExpenseCategory().getId();
                if (cid != null && catIds.contains(cid)) {
                    BigDecimal txAmount = (t.getAmount() != null) ? t.getAmount() : BigDecimal.ZERO;
                    spent = spent.add(txAmount);
                    String cName = t.getExpenseCategory().getName();
                    byCat.put(cName, byCat.getOrDefault(cName, BigDecimal.ZERO).add(txAmount));
                    groupTx.add(t);
                }
            }

            // Сортируем операции проекции от свежих к более ранним для окна детализации
            groupTx.sort(Comparator.comparing(Transaction::getDate, Comparator.nullsLast(Comparator.reverseOrder()))
                    .thenComparing(Transaction::getId, Comparator.nullsLast(Comparator.reverseOrder())));

            BigDecimal limit = (g.getLimitAmount() != null) ? g.getLimitAmount() : BigDecimal.ZERO;
            BigDecimal remaining = limit.subtract(spent);

            double pct = 0.0;
            if (limit.compareTo(BigDecimal.ZERO) > 0) {
                pct = spent.multiply(BigDecimal.valueOf(100))
                        .divide(limit, 1, RoundingMode.HALF_UP)
                        .doubleValue();
            }
            double barPct = Math.min(100.0, Math.max(0.0, pct));

            // Определяем цвет светофора: до 75% — зелёный, 75..100% — жёлтый, свыше 100% — красный
            String color = "green";
            if (pct > 100.0) {
                color = "red";
            } else if (pct >= 75.0) {
                color = "amber";
            }

            result.add(new BudgetGroupCardDto(
                    g.getId(),
                    g.getYear(),
                    (g.getName() != null) ? g.getName() : "Без названия",
                    limit,
                    spent,
                    remaining,
                    pct,
                    barPct,
                    color,
                    Collections.unmodifiableSet(catIds),
                    catNames,
                    Collections.unmodifiableMap(byCat),
                    Collections.unmodifiableList(groupTx)
            ));
        }

        return result;
    }
    /**
     * Создаёт новую контрольную проекцию (#Д) на указанный календарный год (#Б).
     *
     * @param year        календарный год (#Б)
     * @param name        название проекции (#Д)
     * @param limitAmount годовой ориентир (#Г), должен быть строго больше нуля
     * @param categoryIds список ID категорий расходов (#А), включаемых в проекцию
     * @throws IllegalArgumentException при некорректных параметрах или дублировании названия в рамках года
     */
    @Transactional
    public void createGroup(int year, String name, BigDecimal limitAmount, List<Long> categoryIds) {
        String cleanName = (name != null) ? name.trim() : "";
        if (cleanName.isEmpty()) {
            serviceTools.log("Ошибка бюджета (" + year + " г.): попытка создать проекцию с пустым названием.");
            throw new IllegalArgumentException("Название проекции контроля не может быть пустым!");
        }
        if (limitAmount == null || limitAmount.compareTo(BigDecimal.ZERO) <= 0) {
            serviceTools.log("Ошибка бюджета (" + year + " г.): некорректный ориентир (" + limitAmount + ") для «" + cleanName + "».");
            throw new IllegalArgumentException("Годовой ориентир (#Г) должен быть больше нуля!");
        }
        if (categoryIds == null || categoryIds.isEmpty()) {
            serviceTools.log("Ошибка бюджета (" + year + " г.): не выбраны категории для проекции «" + cleanName + "».");
            throw new IllegalArgumentException("Выберите хотя бы один тип трат (#А) для контроля!");
        }
        if (budgetGroupRepo.findByYearAndNameIgnoreCase(year, cleanName).isPresent()) {
            serviceTools.log("Ошибка бюджета (" + year + " г.): дубликат проекции «" + cleanName + "».");
            throw new IllegalArgumentException("Проекция «" + cleanName + "» в " + year + " году уже существует!");
        }

        Set<ExpenseCategory> categories = new LinkedHashSet<>(expenseCategoryRepo.findAllById(categoryIds));
        if (categories.isEmpty()) {
            serviceTools.log("Ошибка бюджета (" + year + " г.): выбранные категории ID=" + categoryIds + " не найдены в БД.");
            throw new IllegalArgumentException("Выбранные типы трат не найдены.");
        }

        budgetGroupRepo.save(new BudgetGroup(year, cleanName, limitAmount, categories));
        serviceTools.log("Бюджет (" + year + " г.): добавлена проекция «" + cleanName + "» с ориентиром " + limitAmount + " ₽");
    }

    /**
     * Обновляет название, годовой ориентир (#Г) и состав категорий (#А) существующей проекции.
     *
     * @param id          идентификатор проекции в БД
     * @param name        новое название проекции (#Д)
     * @param limitAmount новый годовой ориентир (#Г)
     * @param categoryIds обновлённый список ID категорий (#А)
     * @throws IllegalArgumentException если проекция не найдена или параметры некорректны
     */
    @Transactional
    public void updateGroup(Long id, String name, BigDecimal limitAmount, List<Long> categoryIds) {
        if (id == null) {
            serviceTools.log("Ошибка бюджета: попытка обновить проекцию с id=null.");
            throw new IllegalArgumentException("Не указан идентификатор проекции.");
        }

        BudgetGroup group = budgetGroupRepo.findById(id)
                .orElseThrow(() -> {
                    serviceTools.log("Ошибка бюджета: проекция с ID=" + id + " не найдена при редактировании.");
                    return new IllegalArgumentException("Проекция контроля с ID=" + id + " не найдена.");
                });

        String cleanName = (name != null) ? name.trim() : "";
        if (cleanName.isEmpty()) {
            serviceTools.log("Ошибка бюджета (ID=" + id + "): указано пустое название при редактировании.");
            throw new IllegalArgumentException("Название проекции контроля не может быть пустым!");
        }
        if (limitAmount == null || limitAmount.compareTo(BigDecimal.ZERO) <= 0) {
            serviceTools.log("Ошибка бюджета (ID=" + id + "): некорректный ориентир (" + limitAmount + ").");
            throw new IllegalArgumentException("Годовой ориентир (#Г) должен быть больше нуля!");
        }
        if (categoryIds == null || categoryIds.isEmpty()) {
            serviceTools.log("Ошибка бюджета (ID=" + id + "): не выбрана ни одна категория для «" + cleanName + "».");
            throw new IllegalArgumentException("Выберите хотя бы один тип трат (#А) для контроля!");
        }

        budgetGroupRepo.findByYearAndNameIgnoreCase(group.getYear(), cleanName).ifPresent(existing -> {
            if (!existing.getId().equals(id)) {
                serviceTools.log("Ошибка бюджета (" + group.getYear() + " г.): конфликт имён при переименовании в «" + cleanName + "».");
                throw new IllegalArgumentException("Проекция «" + cleanName + "» в " + group.getYear() + " году уже существует!");
            }
        });

        Set<ExpenseCategory> categories = new LinkedHashSet<>(expenseCategoryRepo.findAllById(categoryIds));
        if (categories.isEmpty()) {
            serviceTools.log("Ошибка бюджета (ID=" + id + "): выбранные категории не найдены в БД.");
            throw new IllegalArgumentException("Выбранные типы трат не найдены.");
        }

        group.setName(cleanName);
        group.setLimitAmount(limitAmount);
        group.setCategories(categories);
        budgetGroupRepo.save(group);

        serviceTools.log("Бюджет (" + group.getYear() + " г.): обновлена проекция «" + cleanName + "» (ориентир " + limitAmount + " ₽)");
    }

    /**
     * Удаляет контрольную проекцию по её идентификатору.
     *
     * @param id идентификатор удаляемой проекции
     * @throws IllegalArgumentException если проекция не найдена
     */
    @Transactional
    public void deleteGroup(Long id) {
        if (id == null) {
            serviceTools.log("Ошибка бюджета: попытка удалить проекцию с id=null.");
            throw new IllegalArgumentException("Не указан идентификатор проекции.");
        }

        BudgetGroup group = budgetGroupRepo.findById(id)
                .orElseThrow(() -> {
                    serviceTools.log("Ошибка бюджета: проекция ID=" + id + " не найдена при удалении.");
                    return new IllegalArgumentException("Проекция контроля не найдена.");
                });

        String name = group.getName();
        int year = group.getYear();
        budgetGroupRepo.delete(group);
        serviceTools.log("Бюджет (" + year + " г.): удалена проекция «" + name + "»");
    }

    /**
     * Копирует все проекции (#Д), их состав категорий (#А) и годовые ориентиры (#Г)
     * из предыдущего года ({@code targetYear - 1}) в целевой год {@code targetYear}.
     * Проекции, названия которых уже есть в целевом году, пропускаются без перезаписи.
     *
     * @param targetYear целевой год, в который переносятся настройки
     * @return количество успешно скопированных проекций (&gt;= 1)
     * @throws IllegalArgumentException если в прошлом году нет проекций или все они уже скопированы
     */
    @Transactional
    public int copyFromPreviousYear(int targetYear) {
        int currentYear = LocalDate.now().getYear();
        if (targetYear != currentYear) {
            serviceTools.log("Ошибка бюджета (" + targetYear + " г.): попытка копирования не в текущий год (" + currentYear + " г.).");
            throw new IllegalArgumentException("Копирование из прошлого года доступно только для текущего (" + currentYear + ") года.");
        }

        int sourceYear = targetYear - 1;
        List<BudgetGroup> prevGroups = budgetGroupRepo.findByYearOrderByIdAsc(sourceYear);
        if (prevGroups == null || prevGroups.isEmpty()) {
            serviceTools.log("Ошибка бюджета (" + targetYear + " г.): в " + sourceYear + " году нет проекций для копирования.");
            throw new IllegalArgumentException("В " + sourceYear + " году нет настроенных проекций для копирования.");
        }

        int copied = 0;
        for (BudgetGroup prev : prevGroups) {
            if (prev != null && prev.getName() != null
                    && budgetGroupRepo.findByYearAndNameIgnoreCase(targetYear, prev.getName()).isEmpty()) {
                budgetGroupRepo.save(new BudgetGroup(
                        targetYear,
                        prev.getName(),
                        prev.getLimitAmount(),
                        prev.getCategories()
                ));
                copied++;
            }
        }

        if (copied == 0) {
            serviceTools.log("Бюджет (" + targetYear + " г.): копирование пропущено — все проекции из " + sourceYear + " г. уже существуют.");
            throw new IllegalArgumentException("Все проекции из " + sourceYear + " года уже присутствуют в " + targetYear + " году.");
        }

        serviceTools.log("Бюджет (" + targetYear + " г.): скопировано проекций из " + sourceYear + " г. — " + copied + " шт.");
        return copied;
    }
}
