package ru.finsluzhenie.service;

import org.apache.poi.ss.usermodel.*;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import ru.finsluzhenie.config.ServiceTools;
import ru.finsluzhenie.model.ExpenseCategory;
import ru.finsluzhenie.model.PaymentMethod;
import ru.finsluzhenie.model.Transaction;
import ru.finsluzhenie.repository.ExpenseCategoryRepository;
import ru.finsluzhenie.repository.TransactionRepository;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.springframework.transaction.annotation.Transactional;



/**
 * Сервис аналитики, формирования управленческих отчётов и экспорта данных.
 * Отвечает за:
 * - сводный и детальный расчёт приходов и расходов за произвольный период (с учётом непогашенных подотчётов);
 * - расчёт переходящих остатков (Нал / Безнал) на 1-е число каждого месяца года;
 * - формирование краткой сводки оборотов за текущий календарный месяц;
 * - генерацию отчётов в формате Excel (.xlsx) и выгрузку пакетов данных для LimeReport (.xml и .lrd).
 */
@Service
public class ReportService {

    /**
     * Итоговые агрегированные данные отчёта за выбранный период.
     */
    public record ReportData(
            LocalDate start,
            LocalDate end,
            List<Transaction> incomes,
            List<Transaction> expenses,
            List<Transaction> detailExpenses,
            List<Transaction> projectDetailExpenses,
            BigDecimal totalIncomeCash,
            BigDecimal totalIncomeNonCash,
            BigDecimal totalIncome,
            List<CategoryReportRow> hierarchicalIncomeByCategory,
            BigDecimal totalExpense,
            BigDecimal totalProjectExpense,
            Map<String, BigDecimal> expenseByCategory,
            List<CategoryReportRow> hierarchicalExpenseByCategory,
            Map<String, BigDecimal> expenseByProject
    ) {}

    // Строка таблицы остатков на 1-е число конкретного месяца
    public record MonthlyBalanceRow(
            String monthName,
            LocalDate date,
            BigDecimal cash,
            BigDecimal nonCash,
            BigDecimal total,
            boolean isFuture,
            boolean isCurrent
    ) {}

    // Контейнер блока остатков по месяцам с границами доступных лет
    public record MonthlyBalancesBlock(
            int minYear,
            int maxYear,
            int selectedYear,
            List<MonthlyBalanceRow> rows
    ) {}

    // Сводка приходов, расходов и сальдо за текущий месяц
    public record CurrentMonthSummary(
            BigDecimal income,
            BigDecimal incomeCash,
            BigDecimal incomeNonCash,
            BigDecimal expense,
            BigDecimal expenseCash,
            BigDecimal expenseNonCash,
            BigDecimal diff
    ) {}

    // Строка иерархического отчёта расходов по типам трат (с группировкой по родителю и сортировкой по алфавиту)
    public record CategoryReportRow(
            String displayName,    // Название для вывода ("Церковные" или "Праздники")
            String filterKey,      // Ключ фильтрации для модального окна ("Церковные" или "Церковные → Праздники")
            BigDecimal amount,     // Сумма (для родителя — итог по всей группе)
            boolean isSubCategory, // true для подкатегории, false для 1-го уровня
            boolean hasChildren    // true, если у категории есть подкатегории
    ) {}


    // Контейнер для отдачи сгенерированного файла (имя + содержимое)
    public record ExportFile(String filename, byte[] content) {}

    private final TransactionRepository transactionRepo;
    private final ExpenseCategoryRepository categoryRepo;

    private final JdbcTemplate jdbcTemplate;
    private final UniversalLimeReportService universalLimeReportService;
    private final ServiceTools serviceTools;

    public ReportService(TransactionRepository transactionRepo, ExpenseCategoryRepository categoryRepo, JdbcTemplate jdbcTemplate, UniversalLimeReportService universalLimeReportService, ServiceTools serviceTools ) {
        this.transactionRepo = transactionRepo;
        this.categoryRepo = categoryRepo;

        this.jdbcTemplate = jdbcTemplate;
        this.universalLimeReportService = universalLimeReportService;
        this.serviceTools = serviceTools;
    }

    /**
     * Возвращает все категории расходов для фильтра отчётов.
     */
    public List<ExpenseCategory> getAllCategories() {
        return categoryRepo.findAll();
    }

    /**
     * Возвращает активные родительские категории расходов (1-й уровень), кроме служебной «Подотчет».
     */
    public List<ExpenseCategory> getActiveRootExpenseCategoriesWithoutAdvance() {
        return categoryRepo.findByParentIsNullAndActiveTrueOrderByNameAsc().stream()
                .filter(c -> c != null && !"Подотчет".equalsIgnoreCase(c.getName().trim()))
                .toList();
    }

    /**
     * Собирает и рассчитывает все показатели для 4 отчётов.
     *
     * @param startDate     начало периода (для блоков 1–3; по умолчанию 1-е число текущего месяца)
     * @param endDate       конец периода (для блоков 1–3; по умолчанию сегодня)
     * @param paymentMethod фильтр по счёту (Наличные / Безналичные / null — все счета)
     * @param categoryId    фильтр по статье расходов (null — все статьи)
     * @return готовый объект {@link ReportData} для отображения в контроллере и шаблоне
     */
    public ReportData buildReportData(LocalDate startDate, LocalDate endDate,
                                      PaymentMethod paymentMethod, Long categoryId) {
        LocalDate now = LocalDate.now();
        // Если даты не переданы в фильтре — берём интервал с начала текущего месяца по сегодняшний день
        LocalDate start = (startDate != null) ? startDate : now.withDayOfMonth(1);
        LocalDate end = (endDate != null) ? endDate : now;

        // Загружаем все операции за выбранный период в хронологическом порядке
        List<Transaction> rawList = transactionRepo.findByDateBetweenOrderByDateAscIdAsc(start, end);

        List<Transaction> incomes = new ArrayList<>();
        List<Transaction> expenses = new ArrayList<>();
        List<Transaction> detailExpenses = new ArrayList<>();

        BigDecimal totalIncomeCash = BigDecimal.ZERO;
        BigDecimal totalIncomeNonCash = BigDecimal.ZERO;
        BigDecimal totalExpense = BigDecimal.ZERO;
        Map<String, BigDecimal> expenseByCategory = new LinkedHashMap<>();

        // Вспомогательные структуры для раздельного учёта выдачи в подотчёт и закрытых по нему чеков
        List<Transaction> advanceParents = new ArrayList<>();
        Map<Long, BigDecimal> advanceSpentInPeriod = new HashMap<>();

        // ==================== РАСЧЁТ БЛОКОВ 1–3 (ЗА ВЫБРАННЫЙ ПЕРИОД) ====================
        for (Transaction t : rawList) {
            // Входящий начальный остаток не является текущим оборотом периода
            if (t.isOpeningBalance()) continue;

            // Применяем фильтр по счёту (Наличные / Безналичные), если он выбран
            if (paymentMethod != null && t.getPaymentMethod() != paymentMethod) {
                continue;
            }

            if (t.isIncome()) {
                // В отчёт по приходам включаем только самостоятельные поступления верхнего уровня
                if (t.getParentTransaction() != null) continue;
                incomes.add(t);
                if (t.getPaymentMethod() == PaymentMethod.CASH) {
                    totalIncomeCash = totalIncomeCash.add(t.getAmount());
                } else {
                    totalIncomeNonCash = totalIncomeNonCash.add(t.getAmount());
                }
            } else {
                String catName = (t.getExpenseCategory() != null) ? t.getExpenseCategoryDisplayName() : "Без категории";
                // Проверяем, является ли операция первичной выдачей средств в подотчёт («шапкой» подотчёта)
                boolean isAdvanceParent = (t.getParentTransaction() == null)
                        && "Подотчет".equalsIgnoreCase(catName.trim());

                if (t.getParentTransaction() == null) {
                    // В общий список расходов (Блок 2) попадают все кассовые/безналичные списания верхнего уровня
                    if (matchesCategory(t, categoryId)) {
                        expenses.add(t);
                        totalExpense = totalExpense.add(t.getAmount());
                    }
                    if (isAdvanceParent) {
                        advanceParents.add(t);
                    }
                } else {
                    // Если это вложенный чек подотчёта — прибавляем его сумму к израсходованному по этому подотчёту
                    Long pid = t.getParentTransaction().getId();
                    advanceSpentInPeriod.put(pid, advanceSpentInPeriod.getOrDefault(pid, BigDecimal.ZERO).add(t.getAmount()));
                }

                // В детальную группировку по типам трат (Блок 3) попадают прямые расходы и расшифрованные чеки
                if (!isAdvanceParent) {
                    if (matchesCategory(t, categoryId)) {
                        detailExpenses.add(t);
                        expenseByCategory.put(catName, expenseByCategory.getOrDefault(catName, BigDecimal.ZERO).add(t.getAmount()));
                    }
                }
            }
        }

        // Если фильтр по категории не задан — добавляем в Блок 3 непогашенные остатки по подотчётам
        if (categoryId == null) {
            BigDecimal totalUnclosedAdvance = BigDecimal.ZERO;
            ExpenseCategory unclosedCat = new ExpenseCategory();
            unclosedCat.setName("Подотчет (остаток на руках)");

            for (Transaction adv : advanceParents) {
                BigDecimal spent = advanceSpentInPeriod.getOrDefault(adv.getId(), BigDecimal.ZERO);
                BigDecimal rem = adv.getAmount().subtract(spent);
                if (rem.compareTo(BigDecimal.ZERO) > 0) {
                    totalUnclosedAdvance = totalUnclosedAdvance.add(rem);

                    // Формируем виртуальную строку остатка для модального окна детализации
                    Transaction remItem = new Transaction();
                    remItem.setDate(adv.getDate());
                    remItem.setPaymentMethod(adv.getPaymentMethod());
                    remItem.setExpenseCategory(unclosedCat);
                    remItem.setAmount(rem);
                    String baseComment = (adv.getComment() != null && !adv.getComment().isEmpty()) ? adv.getComment() : "Выдача в подотчет";
                    remItem.setComment(baseComment + " (выдано " + adv.getAmount() + " ₽)");
                    detailExpenses.add(remItem);
                }
            }

            if (totalUnclosedAdvance.compareTo(BigDecimal.ZERO) > 0) {
                expenseByCategory.put("Подотчет (остаток на руках)", totalUnclosedAdvance);
            }
        }

        // ==================== РАСЧЁТ БЛОКА 4: РАСХОДЫ ПО ПРОЕКТАМ ЗА ВСЁ ВРЕМЯ ====================
        Map<String, BigDecimal> expenseByProject = new LinkedHashMap<>();
        List<Transaction> projectDetailExpenses = new ArrayList<>();
        BigDecimal totalProjectExpense = BigDecimal.ZERO;

        List<Transaction> allTransactions = transactionRepo.findAll();
        allTransactions.sort(Comparator.comparing(Transaction::getDate).reversed()
                .thenComparing(Transaction::getId, Comparator.reverseOrder()));

        for (Transaction t : allTransactions) {
            if (!t.isIncome() && t.getProject() != null) {
                if (paymentMethod != null && t.getPaymentMethod() != paymentMethod) {
                    continue;
                }
                if (!matchesCategory(t, categoryId)) {
                    continue;
                }

                String projName = t.getProject().getName();
                expenseByProject.put(projName, expenseByProject.getOrDefault(projName, BigDecimal.ZERO).add(t.getAmount()));
                projectDetailExpenses.add(t);
                totalProjectExpense = totalProjectExpense.add(t.getAmount());
            }
        }

        // Сортируем отчёты прихода и расхода по убыванию даты (сначала свежие операции)
        Comparator<Transaction> descByDate = Comparator.comparing(Transaction::getDate).reversed()
                .thenComparing(Transaction::getId, Comparator.reverseOrder());
        incomes.sort(descByDate);
        expenses.sort(descByDate);

        // ==================== ИЕРАРХИЧЕСКАЯ ГРУППИРОВКА ПРИХОДОВ ПО КАТЕГОРИЯМ И ПОДКАТЕГОРИЯМ ====================
        java.text.Collator ruCollator = java.text.Collator.getInstance(java.util.Locale.forLanguageTag("ru-RU"));
        ruCollator.setStrength(java.text.Collator.PRIMARY);

        Map<String, BigDecimal> incomeRootTotals = new TreeMap<>(ruCollator);
        Map<String, Map<String, BigDecimal>> incomeChildrenByRoot = new TreeMap<>(ruCollator);

        for (Transaction inc : incomes) {
            String fullKey = (inc.getIncomeCategory() != null) ? inc.getIncomeCategoryDisplayName() : "Без категории";
            BigDecimal val = inc.getAmount();

            if (fullKey.contains(" → ")) {
                String[] parts = fullKey.split(" → ", 2);
                String rootName = parts[0].trim();
                String subName = parts[1].trim();
                incomeRootTotals.put(rootName, incomeRootTotals.getOrDefault(rootName, BigDecimal.ZERO).add(val));
                incomeChildrenByRoot.computeIfAbsent(rootName, k -> new TreeMap<>(ruCollator))
                        .put(subName, incomeChildrenByRoot.get(rootName).getOrDefault(subName, BigDecimal.ZERO).add(val));
            } else {
                incomeRootTotals.put(fullKey, incomeRootTotals.getOrDefault(fullKey, BigDecimal.ZERO).add(val));
            }
        }

        List<CategoryReportRow> hierarchicalIncomeRows = new ArrayList<>();
        for (Map.Entry<String, BigDecimal> rootEntry : incomeRootTotals.entrySet()) {
            String rootName = rootEntry.getKey();
            BigDecimal rootSum = rootEntry.getValue();
            Map<String, BigDecimal> subs = incomeChildrenByRoot.get(rootName);
            boolean hasSubs = (subs != null && !subs.isEmpty());

            hierarchicalIncomeRows.add(new CategoryReportRow(rootName, rootName, rootSum, false, hasSubs));
            if (hasSubs) {
                for (Map.Entry<String, BigDecimal> subEntry : subs.entrySet()) {
                    String fullKey = rootName + " → " + subEntry.getKey();
                    hierarchicalIncomeRows.add(new CategoryReportRow(subEntry.getKey(), fullKey, subEntry.getValue(), true, false));
                }
            }
        }



        // ==================== ИЕРАРХИЧЕСКАЯ ГРУППИРОВКА И СОРТИРОВКА ПО АЛФАВИТУ ДЛЯ БЛОКА 3 ====================
        // Для буквы ё - new TreeMap<>(ruCollator);
        ruCollator.setStrength(java.text.Collator.PRIMARY);

        Map<String, BigDecimal> rootTotals = new TreeMap<>(ruCollator);
        Map<String, Map<String, BigDecimal>> childrenByRoot = new TreeMap<>(ruCollator);

        BigDecimal unclosedAdvanceTotal = expenseByCategory.get("Подотчет (остаток на руках)");

        for (Map.Entry<String, BigDecimal> entry : expenseByCategory.entrySet()) {
            String key = entry.getKey();
            BigDecimal val = entry.getValue();
            if ("Подотчет (остаток на руках)".equals(key)) continue;

            if (key.contains(" → ")) {
                String[] parts = key.split(" → ", 2);
                String rootName = parts[0].trim();
                String subName = parts[1].trim();
                rootTotals.put(rootName, rootTotals.getOrDefault(rootName, BigDecimal.ZERO).add(val));
                childrenByRoot.computeIfAbsent(rootName, k -> new TreeMap<>(ruCollator))
                        .put(subName, val);
            } else {
                rootTotals.put(key, rootTotals.getOrDefault(key, BigDecimal.ZERO).add(val));
            }
        }

        List<CategoryReportRow> hierarchicalRows = new ArrayList<>();
        for (Map.Entry<String, BigDecimal> rootEntry : rootTotals.entrySet()) {
            String rootName = rootEntry.getKey();
            BigDecimal rootSum = rootEntry.getValue();
            Map<String, BigDecimal> subs = childrenByRoot.get(rootName);
            boolean hasSubs = (subs != null && !subs.isEmpty());

            hierarchicalRows.add(new CategoryReportRow(rootName, rootName, rootSum, false, hasSubs));
            if (hasSubs) {
                for (Map.Entry<String, BigDecimal> subEntry : subs.entrySet()) {
                    String fullKey = rootName + " → " + subEntry.getKey();
                    hierarchicalRows.add(new CategoryReportRow(subEntry.getKey(), fullKey, subEntry.getValue(), true, false));
                }
            }
        }

        if (unclosedAdvanceTotal != null && unclosedAdvanceTotal.compareTo(BigDecimal.ZERO) > 0) {
            hierarchicalRows.add(new CategoryReportRow("Подотчет (остаток на руках)", "Подотчет (остаток на руках)", unclosedAdvanceTotal, false, false));
        }
        return new ReportData(
                start,
                end,
                incomes,
                expenses,
                detailExpenses,
                projectDetailExpenses,
                totalIncomeCash,
                totalIncomeNonCash,
                totalIncomeCash.add(totalIncomeNonCash),
                hierarchicalIncomeRows,
                totalExpense,
                totalProjectExpense,
                expenseByCategory,
                hierarchicalRows,
                expenseByProject
        );
    }

    /**
     * Проверяет соответствие операции выбранной категории в фильтре отчёта.
     * Если выбрана родительская категория (1-й уровень), учитывает также все её подкатегории.
     */
    private boolean matchesCategory(Transaction t, Long categoryId) {
        if (categoryId == null) {
            return true;
        }
        if (t.getExpenseCategory() == null) {
            return false;
        }
        if (t.getExpenseCategory().getId().equals(categoryId)) {
            return true;
        }
        return t.getExpenseCategory().getParentId() != null
                && t.getExpenseCategory().getParentId().equals(categoryId);
    }


    /**
     * Определяет диапазон лет в базе и формирует таблицу остатков на 1-е число каждого месяца для выбранного года.
     */
    public MonthlyBalancesBlock getMonthlyBalancesBlock(Integer balanceYear) {
        int currentYear = LocalDate.now().getYear();
        int minYear = transactionRepo.findAll().stream()
                .mapToInt(t -> t.getDate().getYear())
                .min()
                .orElse(currentYear);
        int selectedYear = (balanceYear != null) ? Math.max(minYear, Math.min(currentYear, balanceYear)) : currentYear;
        return new MonthlyBalancesBlock(minYear, currentYear, selectedYear, buildMonthlyBalances(selectedYear));
    }

    /**
     * Рассчитывает входящие остатки (Наличные / Безналичные) на 1-е число каждого месяца указанного года.
     * Правило учёта:
     * - записи «Нач. остаток» (openingBalance=true) включаются, если внесены 1-м числом этого месяца или ранее;
     * - обычные операции включаются, если совершены строго до 1-го числа месяца.
     */
    public List<MonthlyBalanceRow> buildMonthlyBalances(int year) {
        List<Transaction> allMain = transactionRepo.findAll().stream()
                .filter(t -> t.getParentTransaction() == null)
                .toList();

        String[] monthNames = {
                "Январь", "Февраль", "Март", "Апрель", "Май", "Июнь",
                "Июль", "Август", "Сентябрь", "Октябрь", "Ноябрь", "Декабрь"
        };

        LocalDate today = LocalDate.now();
        List<MonthlyBalanceRow> rows = new ArrayList<>();

        for (int m = 1; m <= 12; m++) {
            LocalDate firstDay = LocalDate.of(year, m, 1);
            boolean isFuture = firstDay.isAfter(today);
            boolean isCurrent = (year == today.getYear() && m == today.getMonthValue());

            BigDecimal cash = BigDecimal.ZERO;
            BigDecimal nonCash = BigDecimal.ZERO;

            if (!isFuture) {
                for (Transaction t : allMain) {
                    boolean include = t.isOpeningBalance()
                            ? !t.getDate().isAfter(firstDay)
                            : t.getDate().isBefore(firstDay);
                    if (include) {
                        BigDecimal signed = t.isIncome() ? t.getAmount() : t.getAmount().negate();
                        if (t.getPaymentMethod() == PaymentMethod.CASH) {
                            cash = cash.add(signed);
                        } else {
                            nonCash = nonCash.add(signed);
                        }
                    }
                }
            }

            rows.add(new MonthlyBalanceRow(
                    monthNames[m - 1],
                    firstDay,
                    cash,
                    nonCash,
                    cash.add(nonCash),
                    isFuture,
                    isCurrent
            ));
        }

        return rows;
    }

    /**
     * Формирует краткую сводку приходов, расходов и разницы оборотов за текущий календарный месяц.
     */
    public CurrentMonthSummary getCurrentMonthSummary() {
        LocalDate monthStart = LocalDate.now().withDayOfMonth(1);
        LocalDate todayDate = LocalDate.now();
        ReportData currentMonthData = buildReportData(monthStart, todayDate, null, null);

        BigDecimal monthExpenseCash = currentMonthData.expenses().stream()
                .filter(t -> t.getPaymentMethod() == PaymentMethod.CASH)
                .map(Transaction::getAmount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        BigDecimal monthExpenseNonCash = currentMonthData.expenses().stream()
                .filter(t -> t.getPaymentMethod() == PaymentMethod.NON_CASH)
                .map(Transaction::getAmount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        return new CurrentMonthSummary(
                currentMonthData.totalIncome(),
                currentMonthData.totalIncomeCash(),
                currentMonthData.totalIncomeNonCash(),
                currentMonthData.totalExpense(),
                monthExpenseCash,
                monthExpenseNonCash,
                currentMonthData.totalIncome().subtract(currentMonthData.totalExpense())
        );
    }

    /**
     * Генерирует книгу Excel (.xlsx) с отчётом за выбранный период и заданной секцией (ALL / INCOME / EXPENSE).
     */
    public ExportFile generateExcelReport(LocalDate startDate, LocalDate endDate,
                                          PaymentMethod paymentMethod, Long categoryId, String section) throws IOException {

        DateTimeFormatter fmt = DateTimeFormatter.ofPattern("dd-MM-yyyy");
        ReportData data = buildReportData(startDate, endDate, paymentMethod, categoryId);
        String fileName = "FinSluzhenie_" + data.start().format(fmt) + "_" + data.end().format(fmt) + ".xlsx";

        try (Workbook workbook = new XSSFWorkbook(); ByteArrayOutputStream baos = new ByteArrayOutputStream()) {
            Sheet sheet = workbook.createSheet("Отчет");

            CellStyle boldStyle = workbook.createCellStyle();
            Font boldFont = workbook.createFont();
            boldFont.setBold(true);
            boldStyle.setFont(boldFont);

            int rowIdx = 0;

            Row titleRow = sheet.createRow(rowIdx++);
            Cell titleCell = titleRow.createCell(0);
            titleCell.setCellValue("Финансовый отчет «ФинСлужение» за период с " + data.start().format(fmt) + " по " + data.end().format(fmt));
            titleCell.setCellStyle(boldStyle);
            rowIdx++;

            // Секция 1: Приход средств
            if ("ALL".equals(section) || "INCOME".equals(section)) {
                Row hRow = sheet.createRow(rowIdx++);
                hRow.createCell(0).setCellValue("1. ПРИХОД СРЕДСТВ");
                hRow.getCell(0).setCellStyle(boldStyle);

                Row head = sheet.createRow(rowIdx++);
                String[] incCols = {"Дата", "Источник (Счет)", "Тип прихода", "Описание", "Сумма"};
                for (int i = 0; i < incCols.length; i++) {
                    Cell c = head.createCell(i);
                    c.setCellValue(incCols[i]);
                    c.setCellStyle(boldStyle);
                }

                for (Transaction inc : data.incomes()) {
                    Row r = sheet.createRow(rowIdx++);
                    r.createCell(0).setCellValue(inc.getDate().format(fmt));
                    r.createCell(1).setCellValue(inc.getPaymentMethod().getTitle());
                    r.createCell(2).setCellValue(inc.getIncomeCategoryDisplayName());
                    r.createCell(3).setCellValue(inc.getComment() != null ? inc.getComment() : "");
                    r.createCell(4).setCellValue(inc.getAmount().doubleValue());
                }

                Row totInc = sheet.createRow(rowIdx++);
                totInc.createCell(0).setCellValue("Итого приход:");
                totInc.getCell(0).setCellStyle(boldStyle);
                totInc.createCell(4).setCellValue(data.totalIncome().doubleValue());
                totInc.getCell(4).setCellStyle(boldStyle);
                rowIdx++;
            }

            // Секция 2 и 3: Итоги по статьям и детальный реестр расходов
            if ("ALL".equals(section) || "EXPENSE".equals(section)) {
                Row hCat = sheet.createRow(rowIdx++);
                hCat.createCell(0).setCellValue("2. ИТОГИ РАСХОДОВ ПО ТИПАМ ТРАТ");
                hCat.getCell(0).setCellStyle(boldStyle);

                Row catHead = sheet.createRow(rowIdx++);
                catHead.createCell(0).setCellValue("Тип трат");
                catHead.getCell(0).setCellStyle(boldStyle);
                catHead.createCell(1).setCellValue("Потрачено");
                catHead.getCell(1).setCellStyle(boldStyle);

                for (CategoryReportRow row : data.hierarchicalExpenseByCategory()) {
                    Row r = sheet.createRow(rowIdx++);
                    String label = row.isSubCategory() ? "    ↳ " + row.displayName() : row.displayName();
                    r.createCell(0).setCellValue(label);
                    r.createCell(1).setCellValue(row.amount().doubleValue());
                    if (row.hasChildren()) {
                        r.getCell(0).setCellStyle(boldStyle);
                        r.getCell(1).setCellStyle(boldStyle);
                    }
                }
                rowIdx++;

                Row hExp = sheet.createRow(rowIdx++);
                hExp.createCell(0).setCellValue("3. ДЕТАЛЬНЫЙ РЕЕСТР РАСХОДОВ");
                hExp.getCell(0).setCellStyle(boldStyle);

                Row expHead = sheet.createRow(rowIdx++);
                String[] expCols = {"Дата", "Счет", "Тип трат", "Описание", "Сумма"};
                for (int i = 0; i < expCols.length; i++) {
                    Cell c = expHead.createCell(i);
                    c.setCellValue(expCols[i]);
                    c.setCellStyle(boldStyle);
                }

                for (Transaction exp : data.expenses()) {
                    Row r = sheet.createRow(rowIdx++);
                    r.createCell(0).setCellValue(exp.getDate().format(fmt));
                    r.createCell(1).setCellValue(exp.getPaymentMethod().getTitle());
                    r.createCell(2).setCellValue(exp.getExpenseCategoryDisplayName());
                    r.createCell(3).setCellValue(exp.getComment() != null ? exp.getComment() : "");
                    r.createCell(4).setCellValue(exp.getAmount().doubleValue());
                }

                Row totExp = sheet.createRow(rowIdx++);
                totExp.createCell(0).setCellValue("Итого расход:");
                totExp.getCell(0).setCellStyle(boldStyle);
                totExp.createCell(4).setCellValue(data.totalExpense().doubleValue());
                totExp.getCell(4).setCellStyle(boldStyle);
            }

            for (int i = 0; i < 5; i++) {
                sheet.autoSizeColumn(i);
            }
            workbook.write(baos);
            return new ExportFile(fileName, baos.toByteArray());
        }
    }

    /**
     * Генерирует XML-файл операций по наличной кассе за период для печатного генератора LimeReport.
     */
    public byte[] generateLimeReportCashXml(LocalDate startDate, LocalDate endDate) {
        ReportData data = buildReportData(startDate, endDate, PaymentMethod.CASH, null);
        DateTimeFormatter fmt = DateTimeFormatter.ofPattern("dd.MM.yyyy");

        StringBuilder xml = new StringBuilder();
        xml.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
        xml.append("<report>\n");
        xml.append("  <meta>\n");
        xml.append("    <period_text>").append(escapeXml("с " + data.start().format(fmt) + " по " + data.end().format(fmt))).append("</period_text>\n");
        xml.append("    <total_income>").append(data.totalIncome()).append("</total_income>\n");
        xml.append("    <total_expense>").append(data.totalExpense()).append("</total_expense>\n");
        xml.append("  </meta>\n");

        xml.append("  <incomes>\n");
        for (Transaction t : data.incomes()) {
            String comment = (t.getComment() != null && !t.getComment().isEmpty()) ? t.getComment() : "Приход наличных";
            xml.append("    <row>\n");
            xml.append("      <doc_date>").append(t.getDate().format(fmt)).append("</doc_date>\n");
            xml.append("      <comment>").append(escapeXml(comment)).append("</comment>\n");
            xml.append("      <amount>").append(t.getAmount()).append("</amount>\n");
            xml.append("    </row>\n");
        }
        xml.append("  </incomes>\n");

        xml.append("  <expenses>\n");
        for (Transaction t : data.expenses()) {
            String catName = (t.getExpenseCategory() != null) ? t.getExpenseCategoryDisplayName() : "—";
            String comment = (t.getComment() != null && !t.getComment().isEmpty()) ? t.getComment() : "";
            xml.append("    <row>\n");
            xml.append("      <doc_date>").append(t.getDate().format(fmt)).append("</doc_date>\n");
            xml.append("      <category_name>").append(escapeXml(catName)).append("</category_name>\n");
            xml.append("      <comment>").append(escapeXml(comment)).append("</comment>\n");
            xml.append("      <amount>").append(t.getAmount()).append("</amount>\n");
            xml.append("    </row>\n");
        }
        xml.append("  </expenses>\n");
        xml.append("</report>");

        return xml.toString().getBytes(StandardCharsets.UTF_8);
    }

    /**
     * Формирует ZIP-пакет .lrd (data.xml + шаблон report.xml) с остатками на 1-е число месяца для LimeReport.
     */
    public byte[] generateLimeReportBalancesLrd(Integer balanceYear) throws IOException {
        MonthlyBalancesBlock block = getMonthlyBalancesBlock(balanceYear);
        DateTimeFormatter fmt = DateTimeFormatter.ofPattern("dd.MM.yyyy");

        StringBuilder xml = new StringBuilder();
        xml.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
        xml.append("<items>\n");
        for (MonthlyBalanceRow r : block.rows()) {
            xml.append("  <RequestItem>\n");
            xml.append("    <Year>").append(block.selectedYear()).append("</Year>\n");
            xml.append("    <MonthName>").append(escapeXml(r.monthName())).append("</MonthName>\n");
            xml.append("    <Date>").append(r.date().format(fmt)).append("</Date>\n");
            xml.append("    <Cash>").append(r.isFuture() ? "—" : r.cash().toPlainString()).append("</Cash>\n");
            xml.append("    <NonCash>").append(r.isFuture() ? "—" : r.nonCash().toPlainString()).append("</NonCash>\n");
            xml.append("    <Total>").append(r.isFuture() ? "—" : r.total().toPlainString()).append("</Total>\n");
            xml.append("  </RequestItem>\n");
        }
        xml.append("</items>");

        ClassPathResource templateResource = new ClassPathResource("static/table_1.xml");
        byte[] templateBytes = templateResource.getInputStream().readAllBytes();

        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (ZipOutputStream zos = new ZipOutputStream(baos, StandardCharsets.UTF_8)) {
            zos.putNextEntry(new ZipEntry("data.xml"));
            zos.write(xml.toString().getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();

            zos.putNextEntry(new ZipEntry("report.xml"));
            zos.write(templateBytes);
            zos.closeEntry();
        }
        return baos.toByteArray();
    }

    /**
     * Экранирует спецсимволы XML в строковых значениях.
     */
    private String escapeXml(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&apos;");
    }

    /**
     * Выполняет глобальный поиск операций (прихода и/или расхода) по описанию без ограничения дат
     * одним оптимизированным SQL-запросом с JOIN справочников (устраняет проблему N+1 запросов Hibernate).
     *
     * @param query поисковая подстрока в описании операции
     * @param type  фильтр типа операции: EXPENSE (только расход), INCOME (только приход) или ALL (все)
     * @return ненулевой список карт данных, строго совместимый с JS-функцией filterByDescription()
     */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> searchTransactionsByDescription(String query, String type) {
        try {
            String cleanQuery = (query != null) ? query.trim() : "";
            if (cleanQuery.isEmpty()) {
                return List.of();
            }

            String cleanType = (type != null) ? type.trim().toUpperCase(Locale.ROOT) : "EXPENSE";

            StringBuilder sql = new StringBuilder("""
                    SELECT
                        CASE
                            WHEN typeof(t.date) = 'integer' THEN strftime('%d-%m-%Y', t.date / 1000, 'unixepoch', 'localtime')
                            ELSE strftime('%d-%m-%Y', t.date)
                        END AS date,
                        CASE WHEN t.income = 1 THEN 'INCOME' ELSE 'EXPENSE' END AS type,
                        CASE WHEN t.income = 1 THEN 'Приход' ELSE 'Расход' END AS typeTitle,
                        CASE t.payment_method
                            WHEN 'CASH' THEN 'Наличные'
                            WHEN 'NON_CASH' THEN 'Безналичные'
                            ELSE COALESCE(t.payment_method, '—')
                        END AS paymentMethod,
                        CASE WHEN t.payment_method = 'NON_CASH' THEN 1 ELSE 0 END AS isNonCash,
                        CASE
                            WHEN t.income = 1 THEN COALESCE(ic.name, '—')
                            WHEN parent_ec.id IS NOT NULL THEN parent_ec.name || ' → ' || ec.name
                            ELSE COALESCE(ec.name, 'Без категории')
                        END AS category,
                        COALESCE(t.comment, '') AS comment,
                        t.amount AS amount
                    FROM transactions t
                    LEFT JOIN income_categories ic ON t.income_category_id = ic.id
                    LEFT JOIN expense_categories ec ON t.category_id = ec.id
                    LEFT JOIN expense_categories parent_ec ON ec.parent_id = parent_ec.id
                    WHERE COALESCE(t.opening_balance, 0) = 0
                      AND NOT (t.income = 0 AND t.parent_id IS NULL AND TRIM(COALESCE(ec.name, '')) IN ('Подотчет', 'подотчет'))
                    """);

            List<Object> args = new ArrayList<>();

            if ("EXPENSE".equals(cleanType)) {
                sql.append(" AND t.income = 0");
            } else if ("INCOME".equals(cleanType)) {
                sql.append(" AND t.income = 1");
            }

            // Готовим варианты регистра для кириллицы (т.к. LOWER() в SQLite не работает с русскими буквами)
            String lower = cleanQuery.toLowerCase(Locale.ROOT);
            String capitalized = lower.substring(0, 1).toUpperCase(Locale.ROOT) + lower.substring(1);
            String upper = cleanQuery.toUpperCase(Locale.ROOT);

            sql.append(" AND (COALESCE(t.comment, '') LIKE ? OR COALESCE(t.comment, '') LIKE ? OR COALESCE(t.comment, '') LIKE ? OR COALESCE(t.comment, '') LIKE ?)");
            args.add("%" + cleanQuery + "%");
            args.add("%" + lower + "%");
            args.add("%" + capitalized + "%");
            args.add("%" + upper + "%");

            sql.append(" ORDER BY t.date DESC, t.id DESC");

            List<Map<String, Object>> rawRows = jdbcTemplate.queryForList(sql.toString(), args.toArray());

            for (Map<String, Object> row : rawRows) {
                row.compute("isNonCash", (k, flag) -> flag != null && ((Number) flag).intValue() == 1);
            }
            return rawRows;

        } catch (Exception ex) {
            serviceTools.log("Ошибка поиска по описанию ('" + query + "', type=" + type + "): " + ex.getMessage());
            return List.of();
        }
    }

    /**
     * Формирует печатный пакет LimeReport (.lrd) по строковому идентификатору формы.
     * Выполняет полный SQL-запрос с учётом всех фильтров пользователя, дополняет каждую
     * полученную строку пользовательскими параметрами в {@link UniversalLimeReportService.ObjectOfUnification}
     * и передаёт готовый набор данных в {@link UniversalLimeReportService#buildLrd}.
     *
     * @param formName         имя шаблона в папке src/main/resources/reports/ (без расширения .xml)
     * @param rawRequestParams все параметры HTTP-запроса, пришедшие со страницы отчётов
     * @return ненулевой массив байтов готового пакета .lrd
     * @throws IOException при ошибке чтения шаблона или упаковки ZIP-архива
     */
    public byte[] prepareAndBuildLimeReport(String formName,
                                            Map<String, String> rawRequestParams) throws IOException {
        try {
            if (formName == null || !formName.matches("^[a-zA-Z0-9_-]+$")) {
                throw new IllegalArgumentException("Некорректное имя формы отчёта: " + formName);
            }

            // 1. Отбираем только пользовательские параметры (исключая системные поля формы)
            Set<String> systemParams = Set.of("_csrf", "formName", "templateName");
            Map<String, String> userParams = new LinkedHashMap<>();
            if (rawRequestParams != null) {
                for (Map.Entry<String, String> entry : rawRequestParams.entrySet()) {
                    if (entry.getKey() != null && !systemParams.contains(entry.getKey())) {
                        userParams.put(entry.getKey(), Objects.requireNonNullElse(entry.getValue(), ""));
                    }
                }
            }

            // 2. Получаем строки данных из БД с учётом всех условий пользователя
            List<Map<String, Object>> dbRows = executeReportQuery(formName, userParams);

            // 3. Объединяем каждую строку БД с пользовательскими параметрами (ObjectOfUnification)
            List<Map<String, Object>> unifiedRows = new ArrayList<>(dbRows.size());
            for (Map<String, Object> dbRow : dbRows) {
                Map<String, Object> unifiedRow = new LinkedHashMap<>(dbRow);
                unifiedRow.putAll(userParams);
                unifiedRows.add(unifiedRow);
            }

            String mainTableName = universalLimeReportService.resolveTableName(Transaction.class);
            var unification = new UniversalLimeReportService.ObjectOfUnification(mainTableName, unifiedRows);

            // 4. Передаём готовый набор строк в универсальный упаковщик
            return universalLimeReportService.buildLrd(formName, unification);

        } catch (Exception ex) {
            serviceTools.log("Ошибка подготовки отчёта LimeReport ('" + formName + "'): " + ex.getMessage());
            throw ex;
        }
    }
    /**
     * Выполняет полный SQL-запрос к базе данных с учётом всех фильтров пользователя,
     * форматированием дат, русским названием счёта и расчётом целых итогов средствами SQLite.
     *
     * @param formName   идентификатор печатной формы
     * @param userParams очищенные пользовательские параметры фильтрации со страницы
     * @return ненулевой список строк результата для объединения в ObjectOfUnification
     */
    private List<Map<String, Object>> executeReportQuery(String formName, Map<String, String> userParams) {
        DateTimeFormatter ruFmt = DateTimeFormatter.ofPattern("dd.MM.yyyy");

        return switch (formName) {
            case "monthly_opening_balances" -> {
                String yearStr = userParams.getOrDefault("balanceYear", "").trim();
                int year = !yearStr.isEmpty() ? Integer.parseInt(yearStr) : LocalDate.now().getYear();
                userParams.put("balanceYear", String.valueOf(year));

                var balanceRows = buildMonthlyBalances(year);
                List<Map<String, Object>> rows = new ArrayList<>(balanceRows.size());
                for (var r : balanceRows) {
                    Map<String, Object> map = new LinkedHashMap<>();
                    map.put("monthName", r.monthName());
                    map.put("date", r.date().format(ruFmt));
                    map.put("cashBalance", r.isFuture() ? "" : r.cash().setScale(0, java.math.RoundingMode.HALF_UP).toPlainString());
                    map.put("nonCashBalance", r.isFuture() ? "" : r.nonCash().setScale(0, java.math.RoundingMode.HALF_UP).toPlainString());
                    map.put("totalBalance", r.isFuture() ? "" : r.total().setScale(0, java.math.RoundingMode.HALF_UP).toPlainString());
                    rows.add(map);
                }
                yield rows;
            }

            case "income_by_category" -> {
                StringBuilder whereClause = new StringBuilder("""
                     WHERE t.income = 1
                       AND COALESCE(t.opening_balance, 0) = 0
                       AND t.parent_id IS NULL
                     """);

                List<Object> args = new ArrayList<>();
                appendUserFilters(whereClause, args, userParams, false);

                String sql = """
                     WITH base AS (
                         SELECT
                             COALESCE(parent_ic.name, ic.name, 'Без категории') AS category_name,
                             CASE WHEN parent_ic.id IS NOT NULL THEN ic.name ELSE '' END AS sub_category_name,
                             SUM(CASE WHEN t.payment_method = 'CASH' THEN t.amount ELSE 0 END) AS raw_cash,
                             SUM(CASE WHEN t.payment_method = 'NON_CASH' THEN t.amount ELSE 0 END) AS raw_non_cash,
                             SUM(t.amount) AS raw_amount
                         FROM transactions t
                         LEFT JOIN income_categories ic ON t.income_category_id = ic.id
                         LEFT JOIN income_categories parent_ic ON ic.parent_id = parent_ic.id
                     """ + whereClause + """
                         GROUP BY
                             COALESCE(parent_ic.name, ic.name, 'Без категории'),
                             CASE WHEN parent_ic.id IS NOT NULL THEN ic.name ELSE '' END
                         HAVING ROUND(raw_amount, 2) > 0
                     ),
                     unioned AS (
                         SELECT
                             category_name,
                             '' AS sub_category_name,
                             CAST(ROUND(SUM(raw_cash), 0) AS INTEGER) AS cash_amount,
                             CAST(ROUND(SUM(raw_non_cash), 0) AS INTEGER) AS non_cash_amount,
                             CAST(ROUND(SUM(raw_amount), 0) AS INTEGER) AS amount,
                             0 AS is_sub
                         FROM base
                         GROUP BY category_name
                         UNION ALL
                         SELECT
                             category_name,
                             sub_category_name,
                             CAST(ROUND(raw_cash, 0) AS INTEGER) AS cash_amount,
                             CAST(ROUND(raw_non_cash, 0) AS INTEGER) AS non_cash_amount,
                             CAST(ROUND(raw_amount, 0) AS INTEGER) AS amount,
                             1 AS is_sub
                         FROM base
                         WHERE sub_category_name <> ''
                     )
                     SELECT
                         category_name,
                         sub_category_name,
                         cash_amount,
                         non_cash_amount,
                         amount,
                         is_sub,
                         SUM(CASE WHEN is_sub = 0 THEN cash_amount ELSE 0 END) OVER() AS totalCash,
                         SUM(CASE WHEN is_sub = 0 THEN non_cash_amount ELSE 0 END) OVER() AS totalNonCash,
                         SUM(CASE WHEN is_sub = 0 THEN amount ELSE 0 END) OVER() AS totalAmount
                     FROM unioned
                     ORDER BY
                         category_name ASC,
                         is_sub ASC,
                         sub_category_name ASC
                     """;

                yield jdbcTemplate.queryForList(sql, args.toArray());
            }

            case "income_statement" -> {
                StringBuilder sql = new StringBuilder("""
                        SELECT
                            t.id,
                            CASE
                                WHEN typeof(t.date) = 'integer' THEN strftime('%d.%m.%Y', t.date / 1000, 'unixepoch', 'localtime')
                                ELSE strftime('%d.%m.%Y', t.date)
                            END AS date,
                            CAST(ROUND(t.amount, 0) AS INTEGER) AS amount,
                            COALESCE(t.comment, '') AS comment,
                            CASE t.payment_method
                                WHEN 'CASH' THEN 'нал. счет'
                                WHEN 'NON_CASH' THEN 'безнал. счет'
                                ELSE COALESCE(t.payment_method, '')
                            END AS payment_method_name,
                            COALESCE(ic.name, '') AS income_category_name,
                            CAST(ROUND(SUM(CASE WHEN t.payment_method = 'CASH' THEN t.amount ELSE 0 END) OVER(), 0) AS INTEGER) AS totalCash,
                            CAST(ROUND(SUM(CASE WHEN t.payment_method = 'NON_CASH' THEN t.amount ELSE 0 END) OVER(), 0) AS INTEGER) AS totalNonCash,
                            CAST(ROUND(SUM(t.amount) OVER(), 0) AS INTEGER) AS totalAmount
                        FROM transactions t
                        LEFT JOIN income_categories ic ON t.income_category_id = ic.id
                        WHERE t.income = 1
                          AND COALESCE(t.opening_balance, 0) = 0
                          AND t.parent_id IS NULL
                        """);
                List<Object> args = new ArrayList<>();
                appendUserFilters(sql, args, userParams, false);
                sql.append(" ORDER BY t.date DESC, t.id DESC");
                yield jdbcTemplate.queryForList(sql.toString(), args.toArray());
            }

            case "expense_statement" -> {
                StringBuilder sql = new StringBuilder("""
                        SELECT
                            t.id,
                            CASE
                                WHEN typeof(t.date) = 'integer' THEN strftime('%d.%m.%Y', t.date / 1000, 'unixepoch', 'localtime')
                                ELSE strftime('%d.%m.%Y', t.date)
                            END AS date,
                            CAST(ROUND(t.amount, 0) AS INTEGER) AS amount,
                            COALESCE(t.comment, '') AS comment,
                            CASE t.payment_method
                                WHEN 'CASH' THEN 'нал. счет'
                                WHEN 'NON_CASH' THEN 'безнал. счет'
                                ELSE COALESCE(t.payment_method, '')
                            END AS payment_method_name,
                            COALESCE(parent_ec.name, ec.name, '') AS category_name,
                            CASE WHEN parent_ec.id IS NOT NULL THEN ec.name ELSE '' END AS sub_category_name,
                            COALESCE(p.name, '') AS project_name,
                            CAST(ROUND(SUM(CASE WHEN t.payment_method = 'CASH' THEN t.amount ELSE 0 END) OVER(), 0) AS INTEGER) AS totalCash,
                            CAST(ROUND(SUM(CASE WHEN t.payment_method = 'NON_CASH' THEN t.amount ELSE 0 END) OVER(), 0) AS INTEGER) AS totalNonCash,
                            CAST(ROUND(SUM(t.amount) OVER(), 0) AS INTEGER) AS totalAmount
                        FROM transactions t
                        LEFT JOIN expense_categories ec ON t.category_id = ec.id
                        LEFT JOIN expense_categories parent_ec ON ec.parent_id = parent_ec.id
                        LEFT JOIN projects p ON t.project_id = p.id
                        WHERE t.income = 0
                          AND COALESCE(t.opening_balance, 0) = 0
                          AND t.parent_id IS NULL
                        """);
                List<Object> args = new ArrayList<>();
                appendUserFilters(sql, args, userParams, true);
                sql.append(" ORDER BY t.date DESC, t.id DESC");
                yield jdbcTemplate.queryForList(sql.toString(), args.toArray());
            }

            case "expense_by_category" -> {
                StringBuilder whereClause = new StringBuilder("""
                        WHERE t.income = 0
                          AND COALESCE(t.opening_balance, 0) = 0
                        """);

                List<Object> args = new ArrayList<>();
                appendUserFilters(whereClause, args, userParams, true);

                String sql = """
                        WITH base AS (
                            SELECT
                                COALESCE(parent_ec.name, ec.name, 'Без категории') AS category_name,
                                CASE WHEN parent_ec.id IS NOT NULL THEN ec.name ELSE '' END AS sub_category_name,
                                SUM(CASE WHEN t.payment_method = 'CASH' THEN
                                    CASE WHEN COALESCE(parent_ec.name, ec.name) = 'Подотчет'
                                         THEN t.amount - COALESCE((SELECT SUM(c.amount) FROM transactions c WHERE c.parent_id = t.id AND c.income = 0), 0)
                                         ELSE t.amount END
                                ELSE 0 END) AS raw_cash,
                                SUM(CASE WHEN t.payment_method = 'NON_CASH' THEN
                                    CASE WHEN COALESCE(parent_ec.name, ec.name) = 'Подотчет'
                                         THEN t.amount - COALESCE((SELECT SUM(c.amount) FROM transactions c WHERE c.parent_id = t.id AND c.income = 0), 0)
                                         ELSE t.amount END
                                ELSE 0 END) AS raw_non_cash,
                                SUM(
                                    CASE WHEN COALESCE(parent_ec.name, ec.name) = 'Подотчет'
                                         THEN t.amount - COALESCE((SELECT SUM(c.amount) FROM transactions c WHERE c.parent_id = t.id AND c.income = 0), 0)
                                         ELSE t.amount END
                                ) AS raw_amount
                            FROM transactions t
                            LEFT JOIN expense_categories ec ON t.category_id = ec.id
                            LEFT JOIN expense_categories parent_ec ON ec.parent_id = parent_ec.id
                        """ + whereClause + """
                            GROUP BY
                                COALESCE(parent_ec.name, ec.name, 'Без категории'),
                                CASE WHEN parent_ec.id IS NOT NULL THEN ec.name ELSE '' END
                            HAVING ROUND(raw_amount, 2) > 0
                        ),
                        unioned AS (
                            SELECT
                                category_name,
                                '' AS sub_category_name,
                                CAST(ROUND(SUM(raw_cash), 0) AS INTEGER) AS cash_amount,
                                CAST(ROUND(SUM(raw_non_cash), 0) AS INTEGER) AS non_cash_amount,
                                CAST(ROUND(SUM(raw_amount), 0) AS INTEGER) AS amount,
                                0 AS is_sub
                            FROM base
                            GROUP BY category_name
                            UNION ALL
                            SELECT
                                category_name,
                                sub_category_name,
                                CAST(ROUND(raw_cash, 0) AS INTEGER) AS cash_amount,
                                CAST(ROUND(raw_non_cash, 0) AS INTEGER) AS non_cash_amount,
                                CAST(ROUND(raw_amount, 0) AS INTEGER) AS amount,
                                1 AS is_sub
                            FROM base
                            WHERE sub_category_name <> ''
                        )
                        SELECT
                            category_name,
                            sub_category_name,
                            cash_amount,
                            non_cash_amount,
                            amount,
                            is_sub,
                            SUM(CASE WHEN is_sub = 0 THEN cash_amount ELSE 0 END) OVER() AS totalCash,
                            SUM(CASE WHEN is_sub = 0 THEN non_cash_amount ELSE 0 END) OVER() AS totalNonCash,
                            SUM(CASE WHEN is_sub = 0 THEN amount ELSE 0 END) OVER() AS totalAmount
                        FROM unioned
                        ORDER BY
                            CASE WHEN category_name = 'Подотчет' THEN 1 ELSE 0 END,
                            category_name ASC,
                            is_sub ASC,
                            sub_category_name ASC
                        """;

                yield jdbcTemplate.queryForList(sql, args.toArray());
            }

            case "search_by_description" -> {
                // Параметры поиска из 5-й карточки: поисковая строка (query) и тип операции (EXPENSE / INCOME / ALL)
                String searchQuery = userParams.getOrDefault("query", "").trim();
                String opType = userParams.getOrDefault("type", "EXPENSE").trim().toUpperCase(Locale.ROOT);

                String typeTitle = switch (opType) {
                    case "INCOME" -> "Только Приход";
                    case "ALL" -> "Приход и Расход";
                    default -> "Только Расход";
                };
                userParams.put("query", searchQuery);
                userParams.put("operationTypeTitle", typeTitle);

                StringBuilder sql = new StringBuilder("""
                        SELECT
                            t.id,
                            CASE
                                WHEN typeof(t.date) = 'integer' THEN strftime('%d.%m.%Y', t.date / 1000, 'unixepoch', 'localtime')
                                ELSE strftime('%d.%m.%Y', t.date)
                            END AS date,
                            CASE WHEN t.income = 1 THEN 'Приход' ELSE 'Расход' END AS operation_type,
                            CAST(ROUND(t.amount, 0) AS INTEGER) AS amount,
                            COALESCE(t.comment, '') AS comment,
                            CASE t.payment_method
                                WHEN 'CASH' THEN 'нал. счет'
                                WHEN 'NON_CASH' THEN 'безнал. счет'
                                ELSE COALESCE(t.payment_method, '')
                            END AS payment_method_name,
                            CASE
                                WHEN t.income = 1 THEN COALESCE(ic.name, '')
                                ELSE COALESCE(parent_ec.name, ec.name, '')
                            END AS category_name,
                            CASE
                                WHEN t.income = 0 AND parent_ec.id IS NOT NULL THEN ec.name
                                ELSE ''
                            END AS sub_category_name,
                            COALESCE(p.name, '') AS project_name,
                            CAST(ROUND(SUM(CASE WHEN t.payment_method = 'CASH' THEN t.amount ELSE 0 END) OVER(), 0) AS INTEGER) AS totalCash,
                            CAST(ROUND(SUM(CASE WHEN t.payment_method = 'NON_CASH' THEN t.amount ELSE 0 END) OVER(), 0) AS INTEGER) AS totalNonCash,
                            CAST(ROUND(SUM(t.amount) OVER(), 0) AS INTEGER) AS totalAmount
                        FROM transactions t
                        LEFT JOIN income_categories ic ON t.income_category_id = ic.id
                        LEFT JOIN expense_categories ec ON t.category_id = ec.id
                        LEFT JOIN expense_categories parent_ec ON ec.parent_id = parent_ec.id
                        LEFT JOIN projects p ON t.project_id = p.id
                        WHERE COALESCE(t.opening_balance, 0) = 0
                          AND NOT (t.income = 0 AND t.parent_id IS NULL AND TRIM(COALESCE(ec.name, '')) IN ('Подотчет', 'подотчет'))
                        """);

                List<Object> args = new ArrayList<>();
                if ("EXPENSE".equals(opType)) {
                    sql.append(" AND t.income = 0");
                } else if ("INCOME".equals(opType)) {
                    sql.append(" AND t.income = 1");
                }

                if (!searchQuery.isEmpty()) {
                    String lower = searchQuery.toLowerCase(Locale.ROOT);
                    String capitalized = lower.substring(0, 1).toUpperCase(Locale.ROOT) + lower.substring(1);
                    String upper = searchQuery.toUpperCase(Locale.ROOT);

                    sql.append(" AND (COALESCE(t.comment, '') LIKE ? OR COALESCE(t.comment, '') LIKE ? OR COALESCE(t.comment, '') LIKE ? OR COALESCE(t.comment, '') LIKE ?)");
                    args.add("%" + searchQuery + "%");
                    args.add("%" + lower + "%");
                    args.add("%" + capitalized + "%");
                    args.add("%" + upper + "%");
                }


                sql.append(" ORDER BY t.date DESC, t.id DESC");
                yield jdbcTemplate.queryForList(sql.toString(), args.toArray());
            }

            case "expense_by_project" -> {
                // Сводный SQL-запрос расходов по проектам за период с целыми суммами
                StringBuilder sql = new StringBuilder("""
                        SELECT
                            COALESCE(p.name, 'Без проекта') AS project_name,
                            CAST(ROUND(SUM(CASE WHEN t.payment_method = 'CASH' THEN t.amount ELSE 0 END), 0) AS INTEGER) AS cash_amount,
                            CAST(ROUND(SUM(CASE WHEN t.payment_method = 'NON_CASH' THEN t.amount ELSE 0 END), 0) AS INTEGER) AS non_cash_amount,
                            CAST(ROUND(SUM(t.amount), 0) AS INTEGER) AS amount,
                            CAST(ROUND(SUM(SUM(CASE WHEN t.payment_method = 'CASH' THEN t.amount ELSE 0 END)) OVER(), 0) AS INTEGER) AS totalCash,
                            CAST(ROUND(SUM(SUM(CASE WHEN t.payment_method = 'NON_CASH' THEN t.amount ELSE 0 END)) OVER(), 0) AS INTEGER) AS totalNonCash,
                            CAST(ROUND(SUM(SUM(t.amount)) OVER(), 0) AS INTEGER) AS totalAmount
                        FROM transactions t
                        LEFT JOIN projects p ON t.project_id = p.id
                        WHERE t.income = 0
                          AND COALESCE(t.opening_balance, 0) = 0
                          AND t.parent_id IS NULL
                          AND t.project_id IS NOT NULL
                        """);

                List<Object> args = new ArrayList<>();
                // Применяем все пользовательские фильтры (даты, счёт, конкретный проект)
                appendUserFilters(sql, args, userParams, false);

                sql.append("""
                         GROUP BY COALESCE(p.name, 'Без проекта')
                         ORDER BY project_name ASC
                        """);

                yield jdbcTemplate.queryForList(sql.toString(), args.toArray());
            }

            default -> throw new IllegalArgumentException("Неизвестный шаблон отчёта: " + formName);
        };
    }

    /**
     * Добавляет в SQL-запрос условия фильтрации по всем параметрам, переданным пользователем.
     */
    /**
     * Добавляет в SQL-запрос условия фильтрации по всем параметрам, переданным пользователем со страницы.
     * Поддерживает как числовой формат хранения дат Hibernate (Unix timestamp в мс),
     * так и строковый формат SQLite ('YYYY-MM-DD').
     *
     * @param sql                    построитель текста SQL-запроса (алиас основной таблицы — 't')
     * @param args                   список позиционных параметров для PreparedStatement
     * @param userParams             карта пользовательских параметров со страницы
     * @param hasExpenseCategoryJoin признак наличия JOIN с таблицей expense_categories (алиас 'ec')
     */
    private void appendUserFilters(StringBuilder sql,
                                   List<Object> args,
                                   Map<String, String> userParams,
                                   boolean hasExpenseCategoryJoin) {
        LocalDate now = LocalDate.now();
        java.time.ZoneId zone = java.time.ZoneId.systemDefault();

        // 1. Дата начала периода (по умолчанию — 1-е число текущего месяца)
        String startDateStr = userParams.getOrDefault("startDate", "").trim();
        LocalDate startLocal = !startDateStr.isEmpty()
                ? LocalDate.parse(startDateStr)
                : now.withDayOfMonth(1);
        userParams.put("startDate", startLocal.toString());

        long startMillis = startLocal.atStartOfDay(zone).toInstant().toEpochMilli();
        sql.append(" AND ((typeof(t.date) = 'integer' AND t.date >= ?) OR (typeof(t.date) = 'text' AND t.date >= ?))");
        args.add(startMillis);
        args.add(startLocal.toString());

        // 2. Дата окончания периода (по умолчанию — последний день текущего месяца)
        String endDateStr = userParams.getOrDefault("endDate", "").trim();
        LocalDate endLocal = !endDateStr.isEmpty()
                ? LocalDate.parse(endDateStr)
                : now.withDayOfMonth(now.lengthOfMonth());
        userParams.put("endDate", endLocal.toString());

        long endMillis = endLocal.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli() - 1;
        sql.append(" AND ((typeof(t.date) = 'integer' AND t.date <= ?) OR (typeof(t.date) = 'text' AND t.date <= ?))");
        args.add(endMillis);
        args.add(endLocal.toString());

        // 3. Фильтр по счёту / способу оплаты (CASH / NON_CASH)
        String paymentMethod = userParams.getOrDefault("paymentMethod", "").trim();
        if (!paymentMethod.isEmpty()) {
            sql.append(" AND t.payment_method = ?");
            args.add(paymentMethod);
        }

        // 4. Фильтр по категории прихода
        String incomeCategoryId = userParams.getOrDefault("incomeCategoryId", "").trim();
        if (!incomeCategoryId.isEmpty()) {
            sql.append(" AND t.income_category_id = ?");
            args.add(Long.parseLong(incomeCategoryId));
        }

        // 5. Фильтр по категории расхода (включая все вложенные подкатегории)
        String categoryId = userParams.getOrDefault("categoryId", "").trim();
        if (!categoryId.isEmpty() && hasExpenseCategoryJoin) {
            long catId = Long.parseLong(categoryId);
            sql.append(" AND (t.category_id = ? OR ec.parent_id = ?)");
            args.add(catId);
            args.add(catId);
        }

        // 6. Фильтр по проекту
        String projectId = userParams.getOrDefault("projectId", "").trim();
        if (!projectId.isEmpty()) {
            sql.append(" AND t.project_id = ?");
            args.add(Long.parseLong(projectId));
        }

        // 7. Фильтр по текстовому описанию (комментарию)
        String comment = userParams.getOrDefault("comment", "").trim();
        if (!comment.isEmpty()) {
            sql.append(" AND LOWER(COALESCE(t.comment, '')) LIKE ?");
            args.add("%" + comment.toLowerCase(Locale.ROOT) + "%");
        }
    }


}
