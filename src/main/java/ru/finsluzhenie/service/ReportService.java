package ru.finsluzhenie.service;

import org.apache.poi.ss.usermodel.*;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;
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

    // Итоговые данные отчёта за выбранный период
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

    public ReportService(TransactionRepository transactionRepo, ExpenseCategoryRepository categoryRepo) {
        this.transactionRepo = transactionRepo;
        this.categoryRepo = categoryRepo;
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

        // ==================== ИЕРАРХИЧЕСКАЯ ГРУППИРОВКА И СОРТИРОВКА ПО АЛФАВИТУ ДЛЯ БЛОКА 3 ====================
        // Для буквы ё - new TreeMap<>(ruCollator);
        java.text.Collator ruCollator = java.text.Collator.getInstance(java.util.Locale.forLanguageTag("ru-RU"));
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
                    r.createCell(2).setCellValue(inc.getIncomeCategory() != null ? inc.getIncomeCategory().getName() : "—");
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

    @Transactional(readOnly = true)
    public List<Map<String, Object>> searchTransactionsByDescription(String query, String type) {
        Locale ruLocale = Locale.forLanguageTag("ru-RU");
        String q = (query == null) ? "" : query.trim().toLowerCase(ruLocale);
        if (q.isEmpty()) {
            return Collections.emptyList();
        }

        DateTimeFormatter fmt = DateTimeFormatter.ofPattern("dd-MM-yyyy");
        List<Transaction> all = transactionRepo.findAll();
        all.sort(Comparator.comparing(Transaction::getDate).reversed()
                .thenComparing(Transaction::getId, Comparator.reverseOrder()));

        List<Map<String, Object>> result = new ArrayList<>();
        for (Transaction tx : all) {
            if (tx.getComment() == null || !tx.getComment().toLowerCase(ruLocale).contains(q)) {
                continue;
            }
            boolean isIncome = tx.isIncome();
            if ("INCOME".equalsIgnoreCase(type) && !isIncome) continue;
            if ("EXPENSE".equalsIgnoreCase(type) && isIncome) continue;

            // Пропускаем родительскую запись «Подотчет», если у неё нет родителя (чтобы не дублировать чеки)
            if (!isIncome && tx.getExpenseCategory() != null
                    && "Подотчет".equalsIgnoreCase(tx.getExpenseCategory().getName().trim())
                    && tx.getParentTransaction() == null) {
                continue;
            }

            String categoryName = isIncome
                    ? (tx.getIncomeCategory() != null ? tx.getIncomeCategory().getName() : "—")
                    : (tx.getExpenseCategory() != null ? tx.getExpenseCategoryDisplayName() : "Без категории");

            Map<String, Object> row = new LinkedHashMap<>();
            row.put("date", tx.getDate().format(fmt));
            row.put("type", isIncome ? "INCOME" : "EXPENSE");
            row.put("typeTitle", isIncome ? "Приход" : "Расход");
            row.put("paymentMethod", tx.getPaymentMethod() != null ? tx.getPaymentMethod().getTitle() : "—");
            row.put("isNonCash", tx.getPaymentMethod() == PaymentMethod.NON_CASH);
            row.put("category", categoryName);
            row.put("comment", tx.getComment());
            row.put("amount", tx.getAmount());
            result.add(row);
        }
        return result;
    }

}
