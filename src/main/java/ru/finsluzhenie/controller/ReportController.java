package ru.finsluzhenie.controller;

import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;

import ru.finsluzhenie.model.PaymentMethod;
import ru.finsluzhenie.service.ReportService;
import ru.finsluzhenie.service.UniversalLimeReportService;

import java.io.IOException;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;



/**
 * Веб-контроллер аналитики, управленческих отчётов и экспорта документов.
 * Отвечает за:
 * - отображение страницы отчётов (/reports) с фильтрами, сводками и остатками на 1-е число месяца;
 * - выгрузку отчёта в формат Microsoft Excel (.xlsx);
 * - формирование XML-файлов и пакетов .lrd для печатного генератора LimeReport.
 */
@Controller
public class ReportController {

    private final ReportService reportService;

    public ReportController(ReportService reportService) {
        this.reportService = reportService;
    }

    /**
     * Формирует модель данных для страницы отчётов за выбранный период и год остатков.
     */
    @GetMapping("/reports")
    public String reports(@RequestParam(required = false) LocalDate startDate,
                          @RequestParam(required = false) LocalDate endDate,
                          @RequestParam(required = false) PaymentMethod paymentMethod,
                          @RequestParam(required = false) Long categoryId,
                          @RequestParam(defaultValue = "ALL") String section,
                          @RequestParam(required = false) Integer balanceYear,
                          Model model) {

        ReportService.ReportData data = reportService.buildReportData(startDate, endDate, paymentMethod, categoryId);
        ReportService.MonthlyBalancesBlock balancesBlock = reportService.getMonthlyBalancesBlock(balanceYear);
        ReportService.CurrentMonthSummary monthSummary = reportService.getCurrentMonthSummary();

        // Параметры фильтрации периода
        model.addAttribute("startDate", data.start());
        model.addAttribute("endDate", data.end());
        model.addAttribute("selectedMethod", paymentMethod);
        model.addAttribute("selectedCategoryId", categoryId);
        model.addAttribute("section", section);

        // Обороты и детализация операций за период
        model.addAttribute("incomes", data.incomes());
        model.addAttribute("expenses", data.expenses());
        model.addAttribute("detailExpenses", data.detailExpenses());
        model.addAttribute("totalIncomeCash", data.totalIncomeCash());
        model.addAttribute("totalIncomeNonCash", data.totalIncomeNonCash());
        model.addAttribute("totalIncome", data.totalIncome());
        model.addAttribute("totalExpense", data.totalExpense());
        model.addAttribute("netPeriod", data.totalIncome().subtract(data.totalExpense()));
        model.addAttribute("expenseByCategory", data.expenseByCategory());
        model.addAttribute("hierarchicalExpenseByCategory", data.hierarchicalExpenseByCategory());
        model.addAttribute("expenseByProject", data.expenseByProject());



        model.addAttribute("categories", reportService.getActiveRootExpenseCategoriesWithoutAdvance());

        model.addAttribute("paymentMethods", PaymentMethod.values());
        model.addAttribute("printDate", LocalDate.now());

        // Таблица переходящих остатков на 1-е число каждого месяца
        model.addAttribute("minYear", balancesBlock.minYear());
        model.addAttribute("maxYear", balancesBlock.maxYear());
        model.addAttribute("selectedYear", balancesBlock.selectedYear());
        model.addAttribute("monthlyBalances", balancesBlock.rows());

        // Краткая сводка за текущий календарный месяц
        model.addAttribute("monthIncome", monthSummary.income());
        model.addAttribute("monthIncomeCash", monthSummary.incomeCash());
        model.addAttribute("monthIncomeNonCash", monthSummary.incomeNonCash());
        model.addAttribute("monthExpense", monthSummary.expense());
        model.addAttribute("monthExpenseCash", monthSummary.expenseCash());
        model.addAttribute("monthExpenseNonCash", monthSummary.expenseNonCash());
        model.addAttribute("monthDiff", monthSummary.diff());

        model.addAttribute("projectDetailExpenses", data.projectDetailExpenses());
        model.addAttribute("totalProjectExpense", data.totalProjectExpense());

        model.addAttribute("hierarchicalIncomeByCategory", data.hierarchicalIncomeByCategory());



        return "reports";
    }

    /**
     * Формирует и отдаёт на скачивание файл отчёта в формате Excel (.xlsx).
     */
    @GetMapping("/reports/excel")
    public ResponseEntity<byte[]> exportExcel(@RequestParam(required = false) LocalDate startDate,
                                              @RequestParam(required = false) LocalDate endDate,
                                              @RequestParam(required = false) PaymentMethod paymentMethod,
                                              @RequestParam(required = false) Long categoryId,
                                              @RequestParam(defaultValue = "ALL") String section) throws IOException {
        ReportService.ExportFile file = reportService.generateExcelReport(startDate, endDate, paymentMethod, categoryId, section);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + file.filename() + "\"")
                .contentType(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .body(file.content());
    }

    /**
     * Выгружает XML-данные операций по наличной кассе за период для LimeReport.
     */
    @GetMapping("/reports/limereport-cash")
    public ResponseEntity<byte[]> exportLimeReportCash(@RequestParam(required = false) LocalDate startDate,
                                                       @RequestParam(required = false) LocalDate endDate) {
        byte[] bytes = reportService.generateLimeReportCashXml(startDate, endDate);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"finsluzhenie_cash.xml\"")
                .contentType(MediaType.APPLICATION_XML)
                .body(bytes);
    }

    /**
     * ЕДИНЫЙ обработчик формирования печатных пакетов LimeReport (.lrd) для всех отчётов.
     * Принимает строковый идентификатор печатной формы (formName) и все пользовательские параметры
     * фильтрации со страницы, делегируя сборку SQL-запроса, генерацию data.xml и упаковку
     * с шаблоном report.xml единому сервису {@link UniversalLimeReportService}.
     *
     * @param formName  строковый идентификатор печатной формы (имя шаблона в resources/reports/)
     * @param allParams карта всех параметров запроса, переданных со страницы
     * @return HTTP-ответ с готовым архивом .lrd для скачивания
     * @throws IOException при ошибке чтения шаблона или упаковки ZIP-архива
     */
    @GetMapping("/reports/limereport")
    public ResponseEntity<byte[]> exportLimeReport(
            @RequestParam String formName,
            @RequestParam Map<String, String> allParams) throws IOException {

        byte[] bytes = reportService.prepareAndBuildLimeReport(formName, allParams);

        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + formName + ".lrd\"")
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .body(bytes);
    }

    /**
     * Глобальный поиск операций (прихода и расхода) по описанию без ограничения по датам.
     */
    @GetMapping("/api/reports/search-by-description")
    @ResponseBody
    public ResponseEntity<List<Map<String, Object>>> searchByDescription(
            @RequestParam(defaultValue = "") String query,
            @RequestParam(defaultValue = "EXPENSE") String type) {
        return ResponseEntity.ok(reportService.searchTransactionsByDescription(query, type));
    }
}
