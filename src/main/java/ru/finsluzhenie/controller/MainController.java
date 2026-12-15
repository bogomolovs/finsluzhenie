package ru.finsluzhenie.controller;

import jakarta.servlet.http.HttpSession;
import org.springframework.data.domain.Page;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import ru.finsluzhenie.config.DataInitializer;
import ru.finsluzhenie.config.ServiceTools;
import ru.finsluzhenie.model.ClosedPeriod;
import ru.finsluzhenie.model.PaymentMethod;
import ru.finsluzhenie.model.Transaction;
import ru.finsluzhenie.service.CategoryService;
import ru.finsluzhenie.service.PeriodLockService;
import ru.finsluzhenie.service.TransactionService;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import ru.finsluzhenie.model.UserRole;
import ru.finsluzhenie.service.UserService;

import org.springframework.http.ResponseEntity;
import ru.finsluzhenie.model.Project;
import java.util.Map;

import org.springframework.jdbc.core.JdbcTemplate;
import java.util.ArrayList;



/**
 * Главный веб-контроллер приложения «ФинСлужение».
 * Отвечает за:
 * - отображение основной страницы журнала операций (/), текущих остатков и состояния сессии фильтров;
 * - обработку HTTP-запросов на добавление, редактирование и удаление приходов и расходов;
 * - управление справочниками категорий расходов и приходов через модальные окна;
 * - навигацию и обработку операций внутри карточки подотчёта (/advance/{id}).
 */
@Controller
public class MainController {

    private final TransactionService transactionService;
    private final CategoryService categoryService;
    private final PeriodLockService periodLockService;
    private final ServiceTools serviceTools;
    private final UserService userService;
    private final JdbcTemplate jdbcTemplate;

    /**
     * Конструктор внедрения зависимостей главного веб-контроллера.
     *
     * @param transactionService сервис управления финансовыми операциями и подотчётами
     * @param categoryService    сервис управления справочниками категорий
     * @param periodLockService  сервис контроля закрытия расчётных периодов
     * @param serviceTools       инструмент аудит-логирования и проверки состояния лога
     * @param userService        сервис управления учётными записями пользователей
     */
    public MainController(TransactionService transactionService,
                          CategoryService categoryService,
                          PeriodLockService periodLockService,
                          ServiceTools serviceTools,
                          UserService userService,
                          JdbcTemplate jdbcTemplate) {
        this.transactionService = transactionService;
        this.categoryService = categoryService;
        this.periodLockService = periodLockService;
        this.serviceTools = serviceTools;
        this.userService = userService;
        this.jdbcTemplate = jdbcTemplate;
    }

    /**
     * Отображает страницу входа в систему.
     * Если предыдущая попытка авторизации завершилась ошибкой, извлекает из HTTP-сессии
     * последний введённый логин для подстановки в форму и сразу очищает сессию.
     *
     * @param session текущая HTTP-сессия пользователя
     * @param model   модель представления для передачи атрибута {@code lastUsername}
     * @return имя шаблона страницы авторизации ({@code "login"})
     */
    @GetMapping("/login")
    public String login(HttpSession session, Model model) {
        String lastUsername = "";
        Object savedLogin = session.getAttribute("LAST_LOGIN_USERNAME");
        if (savedLogin != null) {
            lastUsername = savedLogin.toString();
            session.removeAttribute("LAST_LOGIN_USERNAME");
        }
        model.addAttribute("lastUsername", lastUsername);
        return "login";
    }


    /**
     * Формирует главную страницу приложения:
     * - управляет сохранением или сбросом выбранного периода фильтра в HttpSession;
     * - загружает страницу журнала операций, текущие балансы и метаданные подотчётов;
     * - передаёт в шаблон справочники категорий, дату закрытия периода и версии ПО/БД.
     */
    @GetMapping("/")
    public String index(@RequestParam(defaultValue = "0") int page,
                        @RequestParam(required = false) LocalDate fromDate,
                        @RequestParam(required = false) LocalDate toDate,
                        @RequestParam(defaultValue = "false") boolean asc,
                        @RequestParam(defaultValue = "false") boolean keepFilter,
                        @RequestParam(defaultValue = "false") boolean filterSubmitted,
                        @RequestParam(defaultValue = "false") boolean reset,
                        @RequestParam(defaultValue = "false") boolean accessDenied,
                        HttpSession session,
                        Model model) {
        LocalDate currentDate = LocalDate.now();

        if (reset) {
            // При сбросе возвращаем период «за последний месяц» и сразу закрепляем его в сессии
            fromDate = currentDate.minusMonths(1);
            toDate = currentDate;
            asc = false;
            keepFilter = true;
            session.setAttribute("savedFromDate", fromDate);
            session.setAttribute("savedToDate", toDate);
            session.setAttribute("savedAsc", false);
            session.setAttribute("savedKeepFilter", true);
        } else if (filterSubmitted) {
            // Пользователь явно нажал кнопку «Показать» в форме фильтра журнала
            if (keepFilter) {
                session.setAttribute("savedFromDate", fromDate);
                session.setAttribute("savedToDate", toDate);
                session.setAttribute("savedAsc", asc);
                session.setAttribute("savedKeepFilter", true);
            } else {
                session.removeAttribute("savedFromDate");
                session.removeAttribute("savedToDate");
                session.removeAttribute("savedAsc");
                session.removeAttribute("savedKeepFilter");
            }
        } else if (Boolean.TRUE.equals(session.getAttribute("savedKeepFilter"))) {
            // Восстанавливаем закреплённый фильтр при возврате после добавления/правки операции или листания страниц
            keepFilter = true;
            if (fromDate == null) fromDate = (LocalDate) session.getAttribute("savedFromDate");
            if (toDate == null) toDate = (LocalDate) session.getAttribute("savedToDate");
            if (!asc && Boolean.TRUE.equals(session.getAttribute("savedAsc"))) asc = true;
        } else if (fromDate == null && toDate == null) {
            // Первый вход на страницу: устанавливаем период за последний месяц и запоминаем его
            fromDate = currentDate.minusMonths(1);
            toDate = currentDate;
            keepFilter = true;
            session.setAttribute("savedFromDate", fromDate);
            session.setAttribute("savedToDate", toDate);
            session.setAttribute("savedAsc", asc);
            session.setAttribute("savedKeepFilter", true);
        }

        int safePage = Math.max(0, page);

        // Получаем данные журнала, балансы и служебные индикаторы из сервисного слоя
        Page<Transaction> txPage = transactionService.getJournalPage(safePage, fromDate, toDate, asc);
        TransactionService.BalanceSummary balances = transactionService.calculateCurrentBalances(currentDate);
        TransactionService.AdvanceMeta meta = transactionService.getJournalMetadata();

        // Карточки текущих остатков на сегодня
        model.addAttribute("currentDate", currentDate);
        model.addAttribute("cashBalance", balances.cash());
        model.addAttribute("nonCashBalance", balances.nonCash());
        model.addAttribute("totalBalance", balances.total());

        // Данные таблицы журнала, пагинации и состояния фильтров
        model.addAttribute("transactions", txPage.getContent());
        model.addAttribute("currentPage", safePage);
        model.addAttribute("totalPages", Math.max(1, txPage.getTotalPages()));
        model.addAttribute("hasPrev", txPage.hasPrevious());
        model.addAttribute("hasNext", txPage.hasNext());
        model.addAttribute("fromDate", fromDate);
        model.addAttribute("toDate", toDate);
        model.addAttribute("asc", asc);
        model.addAttribute("keepFilter", keepFilter);

        // Справочники и значения по умолчанию для форм ввода
        model.addAttribute("incomeCategories", categoryService.getActiveIncomeCategories());
        model.addAttribute("paymentMethods", PaymentMethod.values());
        if (!model.containsAttribute("today")) model.addAttribute("today", currentDate);
        if (!model.containsAttribute("lastPaymentMethod")) model.addAttribute("lastPaymentMethod", PaymentMethod.CASH);

        // Служебные флаги: аудит-лог, закрытые подотчёты, используемые категории, версии ПО и БД
        model.addAttribute("loggingEnabled", serviceTools.isLoggingEnabled());
        model.addAttribute("advancesWithChildren", meta.advancesWithChildren());
        model.addAttribute("closedAdvances", meta.closedAdvances());
        model.addAttribute("usedCategoryIds", meta.usedExpenseCategoryIds());
        model.addAttribute("usedIncomeCategoryIds", meta.usedIncomeCategoryIds());

        model.addAttribute("appVersion", DataInitializer.APP_VERSION);
        model.addAttribute("dbVersion", periodLockService.getActualDbVersion());
        model.addAttribute("expectedDbVersion", DataInitializer.EXPECTED_DB_VERSION);
        model.addAttribute("dbCompatible", periodLockService.isDbCompatible());

        // Список пользователей и ролей для раздела «Управление пользователями» в окне Сервис
        model.addAttribute("users", userService.getAllUsers());
        model.addAttribute("userRoles", UserRole.values());

        model.addAttribute("projects", categoryService.getActiveProjects());
        model.addAttribute("usedProjectIds", meta.usedProjectIds());

        model.addAttribute("categories", categoryService.getActiveRootExpenseCategories());
        model.addAttribute("subCategories", categoryService.getActiveSubCategories());


        // Список закрытых периодов и набор ID транзакций текущей страницы, попавших в закрытые интервалы
        List<ClosedPeriod> closedPeriods = periodLockService.getAllClosedPeriods();
        model.addAttribute("closedPeriods", closedPeriods);

        Set<Long> closedTransactionIds = txPage.getContent().stream()
                .filter(t -> closedPeriods.stream().anyMatch(p -> !t.getDate().isBefore(p.getStartDate()) && !t.getDate().isAfter(p.getEndDate())))
                .map(Transaction::getId)
                .collect(Collectors.toSet());
        model.addAttribute("closedTransactionIds", closedTransactionIds);

        // Предупреждение при попытке доступа к закрытому разделу (403 Forbidden)
        if (accessDenied) {
            model.addAttribute("errorMsg", "Недостаточно прав: ваша учётная запись работает в режиме только для просмотра и отчётов.");
        }

        return "index";
    }

    /**
     * Обрабатывает форму внесения нового прихода и запоминает выбранный счёт и дату в Flash-атрибутах.
     */
    @PostMapping("/income/add")
    public String addIncome(@RequestParam PaymentMethod paymentMethod,
                            @RequestParam BigDecimal amount,
                            @RequestParam LocalDate date,
                            @RequestParam(required = false) Long incomeCategoryId,
                            @RequestParam(required = false) String comment,
                            RedirectAttributes ra) {
        try {
            LocalDate savedDate = transactionService.addIncome(paymentMethod, amount, date, incomeCategoryId, comment);
            ra.addFlashAttribute("lastPaymentMethod", paymentMethod);
            ra.addFlashAttribute("today", savedDate);
        } catch (IllegalArgumentException e) {
            ra.addFlashAttribute("errorMsg", e.getMessage());
        }
        return "redirect:/";
    }

    /**
     * Обрабатывает форму внесения нового расхода и запоминает выбранный счёт и дату в Flash-атрибутах.
     */
    @PostMapping("/expense/add")
    public String addExpense(@RequestParam PaymentMethod paymentMethod,
                             @RequestParam BigDecimal amount,
                             @RequestParam LocalDate date,
                             @RequestParam Long categoryId,
                             @RequestParam(required = false) Long subCategoryId,
                             @RequestParam(required = false) Long projectId,
                             @RequestParam(required = false) String comment,
                             RedirectAttributes ra) {
        try {
            Long effectiveCategoryId = (subCategoryId != null) ? subCategoryId : categoryId;
            LocalDate savedDate = transactionService.addExpense(paymentMethod, amount, date, effectiveCategoryId, comment, projectId);
            ra.addFlashAttribute("lastPaymentMethod", paymentMethod);
            ra.addFlashAttribute("today", savedDate);
        } catch (IllegalArgumentException e) {
            ra.addFlashAttribute("errorMsg", e.getMessage());
        }
        return "redirect:/";
    }


    /**
     * Сохраняет изменения существующей операции (прихода или расхода) из модального окна редактирования.
     */
    @PostMapping("/transaction/edit/{id}")
    public String editTransaction(@PathVariable Long id,
                                  @RequestParam PaymentMethod paymentMethod,
                                  @RequestParam BigDecimal amount,
                                  @RequestParam LocalDate date,
                                  @RequestParam(required = false) Long categoryId,
                                  @RequestParam(required = false) Long subCategoryId,
                                  @RequestParam(required = false) String comment,
                                  @RequestParam(defaultValue = "0") int page,
                                  @RequestParam(required = false) LocalDate fromDate,
                                  @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate toDate,
                                  @RequestParam(defaultValue = "false") boolean asc,
                                  @RequestParam(required = false) Long incomeCategoryId,
                                  @RequestParam(required = false) Long projectId,
                                  RedirectAttributes ra) {

        try {
            Long effectiveCategoryId = (subCategoryId != null) ? subCategoryId : categoryId;
            transactionService.editTransaction(id, paymentMethod, amount, date, effectiveCategoryId, incomeCategoryId, projectId, comment);
        } catch (IllegalArgumentException e) {
            ra.addFlashAttribute("errorMsg", e.getMessage());
        }
        return buildRedirectUrl(page, fromDate, toDate, asc);
    }

    /**
     * Удаляет операцию из журнала с сохранением текущей страницы и параметров фильтрации.
     */
    @PostMapping("/transaction/delete/{id}")
    public String deleteTransaction(@PathVariable Long id,
                                    @RequestParam(defaultValue = "0") int page,
                                    @RequestParam(required = false) LocalDate fromDate,
                                    @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate toDate,
                                    @RequestParam(defaultValue = "false") boolean asc,
                                    RedirectAttributes ra) {
        try {
            transactionService.deleteTransaction(id);
        } catch (IllegalArgumentException e) {
            ra.addFlashAttribute("errorMsg", e.getMessage());
        }
        return buildRedirectUrl(page, fromDate, toDate, asc);
    }

    // ==================== УПРАВЛЕНИЕ КАТЕГОРИЯМИ РАСХОДОВ И ПРИХОДОВ ====================

    /**
     * Добавляет новый тип трат в справочник.
     */
    @PostMapping("/category/add")
    public String addCategory(@RequestParam String name, RedirectAttributes ra) {
        try {
            categoryService.addExpenseCategory(name);
            ra.addFlashAttribute("successMsg", "Тип трат «" + name.trim() + "» добавлен.");
        } catch (IllegalArgumentException e) {
            ra.addFlashAttribute("errorMsg", e.getMessage());
        }
        return "redirect:/";
    }

    /**
     * Переименовывает существующий тип трат.
     */
    @PostMapping("/category/edit/{id}")
    public String editCategory(@PathVariable Long id, @RequestParam String name, RedirectAttributes ra) {
        try {
            categoryService.editExpenseCategory(id, name);
            ra.addFlashAttribute("successMsg", "Название типа трат обновлено.");
        } catch (IllegalArgumentException e) {
            ra.addFlashAttribute("errorMsg", e.getMessage());
        }
        return "redirect:/";
    }

    /**
     * Удаляет неиспользуемый тип трат из справочника.
     */
    @PostMapping("/category/delete/{id}")
    public String deleteCategory(@PathVariable Long id, RedirectAttributes ra) {
        try {
            categoryService.deleteExpenseCategory(id);
            ra.addFlashAttribute("successMsg", "Тип трат удален.");
        } catch (IllegalArgumentException e) {
            ra.addFlashAttribute("errorMsg", e.getMessage());
        }
        return "redirect:/";
    }

    /**
     * Добавляет новый тип прихода в справочник.
     */
    @PostMapping("/income-category/add")
    public String addIncomeCategory(@RequestParam String name, RedirectAttributes ra) {
        try {
            categoryService.addIncomeCategory(name);
            ra.addFlashAttribute("successMsg", "Тип прихода «" + name.trim() + "» добавлен.");
        } catch (IllegalArgumentException e) {
            ra.addFlashAttribute("errorMsg", e.getMessage());
        }
        return "redirect:/";
    }

    /**
     * Переименовывает существующий тип прихода.
     */
    @PostMapping("/income-category/edit/{id}")
    public String editIncomeCategory(@PathVariable Long id, @RequestParam String name, RedirectAttributes ra) {
        try {
            categoryService.editIncomeCategory(id, name);
            ra.addFlashAttribute("successMsg", "Тип прихода переименован в «" + name.trim() + "».");
        } catch (IllegalArgumentException e) {
            ra.addFlashAttribute("errorMsg", e.getMessage());
        }
        return "redirect:/";
    }

    /**
     * Удаляет неиспользуемый тип прихода из справочника.
     */
    @PostMapping("/income-category/delete/{id}")
    public String deleteIncomeCategory(@PathVariable Long id, RedirectAttributes ra) {
        try {
            categoryService.deleteIncomeCategory(id);
            ra.addFlashAttribute("successMsg", "Тип прихода «" + id + "» удален.");
        } catch (IllegalArgumentException e) {
            ra.addFlashAttribute("errorMsg", e.getMessage());
        }
        return "redirect:/";
    }

    // ==================== УПРАВЛЕНИЕ СПРАВОЧНИКОМ ПРОЕКТОВ ====================
/* Закомментированы старые методы - переходим на JSON
    *//**
     * Добавляет новый проект в справочник.
     *//*
    @PostMapping("/project/add")
    public String addProject(@RequestParam String name,
                             @RequestParam(required = false) String comment,
                             RedirectAttributes ra) {
        try {
            categoryService.addProject(name, comment);
            ra.addFlashAttribute("successMsg", "Проект «" + name.trim() + "» добавлен.");
        } catch (IllegalArgumentException e) {
            ra.addFlashAttribute("errorMsg", e.getMessage());
        }
        return "redirect:/";
    }

    *//**
     * Обновляет название и комментарий проекта.
     *//*
    @PostMapping("/project/edit/{id}")
    public String editProject(@PathVariable Long id,
                              @RequestParam String name,
                              @RequestParam(required = false) String comment,
                              RedirectAttributes ra) {
        try {
            categoryService.editProject(id, name, comment);
            ra.addFlashAttribute("successMsg", "Проект «" + name.trim() + "» обновлён.");
        } catch (IllegalArgumentException e) {
            ra.addFlashAttribute("errorMsg", e.getMessage());
        }
        return "redirect:/";
    }

    *//**
     * Удаляет неиспользуемый проект из справочника.
     *//*
    @PostMapping("/project/delete/{id}")
    public String deleteProject(@PathVariable Long id, RedirectAttributes ra) {
        try {
            categoryService.deleteProject(id);
            ra.addFlashAttribute("successMsg", "Проект удалён.");
        } catch (IllegalArgumentException e) {
            ra.addFlashAttribute("errorMsg", e.getMessage());
        }
        return "redirect:/";
    }*/

    // ==================== УПРАВЛЕНИЕ СПРАВОЧНИКОМ ПРОЕКТОВ (JSON API) ====================

    /**
     * Добавляет новый проект и возвращает обновлённый список проектов в формате JSON.
     */
    @PostMapping("/project/add")
    @ResponseBody
    public ResponseEntity<?> addProject(@RequestParam String name,
                                        @RequestParam(required = false) String comment) {
        try {
            categoryService.addProject(name, comment);
            return ResponseEntity.ok(buildProjectsJsonResponse("Проект «" + name.trim() + "» добавлен."));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }

    /**
     * Обновляет название и комментарий проекта и возвращает обновлённый список в JSON.
     */
    @PostMapping("/project/edit/{id}")
    @ResponseBody
    public ResponseEntity<?> editProject(@PathVariable Long id,
                                         @RequestParam String name,
                                         @RequestParam(required = false) String comment) {
        try {
            categoryService.editProject(id, name, comment);
            return ResponseEntity.ok(buildProjectsJsonResponse("Проект «" + name.trim() + "» обновлён."));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }

    /**
     * Удаляет неиспользуемый проект и возвращает обновлённый список в JSON.
     */
    @PostMapping("/project/delete/{id}")
    @ResponseBody
    public ResponseEntity<?> deleteProject(@PathVariable Long id) {
        try {
            categoryService.deleteProject(id);
            return ResponseEntity.ok(buildProjectsJsonResponse("Проект удалён."));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }

    /**
     * Собирает единый JSON-ответ со списком активных проектов и набором ID используемых проектов.
     */
    private Map<String, Object> buildProjectsJsonResponse(String message) {
        List<Project> projects = categoryService.getActiveProjects();
        Set<Long> usedIds = transactionService.getJournalMetadata().usedProjectIds();
        return Map.of(
                "message", message,
                "projects", projects,
                "usedProjectIds", usedIds
        );
    }

    // ==================== УПРАВЛЕНИЕ КАТЕГОРИЯМИ И ПОДКАТЕГОРИЯМИ (JSON API) ====================

    @PostMapping("/api/categories/add")
    @ResponseBody
    public ResponseEntity<?> addCategoryOrSubJson(@RequestParam String name,
                                                  @RequestParam(required = false) Long parentId) {
        try {
            categoryService.addExpenseCategoryOrSub(name, parentId);
            return ResponseEntity.ok(buildCategoriesJsonResponse("Запись «" + name.trim() + "» добавлена."));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }

    @PostMapping("/api/categories/edit/{id}")
    @ResponseBody
    public ResponseEntity<?> editCategoryOrSubJson(@PathVariable Long id,
                                                   @RequestParam String name) {
        try {
            categoryService.editExpenseCategory(id, name);
            return ResponseEntity.ok(buildCategoriesJsonResponse("Название обновлено на «" + name.trim() + "»."));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }

    @PostMapping("/api/categories/delete/{id}")
    @ResponseBody
    public ResponseEntity<?> deleteCategoryOrSubJson(@PathVariable Long id) {
        try {
            categoryService.deleteExpenseCategory(id);
            return ResponseEntity.ok(buildCategoriesJsonResponse("Запись удалена."));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }

    @PostMapping("/api/categories/move/{id}")
    @ResponseBody
    public ResponseEntity<?> moveSubCategoryJson(@PathVariable Long id,
                                                 @RequestParam Long targetParentId) {
        try {
            categoryService.moveSubCategoryForCurrentYear(id, targetParentId);
            return ResponseEntity.ok(buildCategoriesJsonResponse("Подкатегория перенесена для операций текущего года."));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }

    private Map<String, Object> buildCategoriesJsonResponse(String message) {
        return Map.of(
                "message", message,
                "categories", categoryService.getActiveRootExpenseCategories(),
                "subCategories", categoryService.getActiveSubCategories(),
                "usedIds", transactionService.getJournalMetadata().usedExpenseCategoryIds()
        );
    }


    // ==================== ДЕТАЛИЗАЦИЯ ПОДОТЧЁТОВ ====================

    /**
     * Открывает страницу расшифровки расходов по конкретной выдаче в подотчёт.
     */
    @GetMapping("/advance/{id}")
    public String advanceDetails(@PathVariable Long id, Model model) {
        TransactionService.AdvanceDetailsDto details = transactionService.getAdvanceDetails(id);
        List<ClosedPeriod> closedPeriods = periodLockService.getAllClosedPeriods();

        Set<Long> closedChildIds = details.children().stream()
                .filter(ch -> closedPeriods.stream().anyMatch(p -> !ch.getDate().isBefore(p.getStartDate()) && !ch.getDate().isAfter(p.getEndDate())))
                .map(Transaction::getId)
                .collect(Collectors.toSet());

        model.addAttribute("parent", details.parent());
        model.addAttribute("children", details.children());
        model.addAttribute("spent", details.spent());
        model.addAttribute("remaining", details.remaining());
        model.addAttribute("isLocked", periodLockService.isDateLocked(details.parent().getDate()));
        model.addAttribute("closedChildIds", closedChildIds);
        model.addAttribute("currentDate", LocalDate.now());
        model.addAttribute("categories", categoryService.getActiveRootExpenseCategoriesWithoutAdvance());
        model.addAttribute("subCategories", categoryService.getActiveSubCategories());
        model.addAttribute("projects", categoryService.getActiveProjects()); // <-- Добавьте эту строку
        return "advance";
    }

    /**
     * Добавляет новый чек / позицию расхода в расшифровку подотчёта.
     */
    @PostMapping("/advance/{id}/add")
    public String addAdvanceItem(@PathVariable Long id,
                                 @RequestParam BigDecimal amount,
                                 @RequestParam(required = false) LocalDate date,
                                 @RequestParam Long categoryId,
                                 @RequestParam(required = false) Long projectId,
                                 @RequestParam(required = false) String comment,
                                 RedirectAttributes ra,
                                 @RequestParam(required = false) Long subCategoryId
    ) {
        try {
            Long effectiveCategoryId = (subCategoryId != null) ? subCategoryId : categoryId;
            PaymentMethod paymentMethod = transactionService.getAdvanceDetails(id).parent().getPaymentMethod();
            transactionService.addAdvanceItem(id, paymentMethod, amount, date, effectiveCategoryId, comment, projectId);
        } catch (IllegalArgumentException e) {
            ra.addFlashAttribute("errorMsg", e.getMessage());
        }
        return "redirect:/advance/" + id;
    }
    /**
     * Сохраняет изменения вложенной позиции расхода внутри подотчёта.
     */
    @PostMapping("/advance/{parentId}/edit/{childId}")
    public String editAdvanceItem(@PathVariable Long parentId,
                                  @PathVariable Long childId,
                                  @RequestParam BigDecimal amount,
                                  @RequestParam(required = false) LocalDate date,
                                  @RequestParam(required = false) Long categoryId,
                                  @RequestParam(required = false) Long projectId,
                                  @RequestParam(required = false) String comment,
                                  RedirectAttributes ra,
                                  @RequestParam(required = false) Long subCategoryId) {
        try {
            Long effectiveCategoryId = (subCategoryId != null) ? subCategoryId : categoryId;
            transactionService.editAdvanceItem(parentId, childId, amount, date, effectiveCategoryId, projectId, comment);
        } catch (IllegalArgumentException e) {
            ra.addFlashAttribute("errorMsg", e.getMessage());
        }
        return "redirect:/advance/" + parentId;
    }

    /**
     * Удаляет вложенную позицию расхода из расшифровки подотчёта.
     */
    @PostMapping("/advance/{parentId}/delete/{childId}")
    public String deleteAdvanceItem(@PathVariable Long parentId,
                                    @PathVariable Long childId,
                                    RedirectAttributes ra) {
        try {
            transactionService.deleteAdvanceItem(parentId, childId);
        } catch (IllegalArgumentException e) {
            ra.addFlashAttribute("errorMsg", e.getMessage());
        }
        return "redirect:/advance/" + parentId;
    }

    // ==================== ПРОСМОТРЩИК ТАБЛИЦ БД (ТОЛЬКО ЧТЕНИЕ, CASHIER) ====================

    @GetMapping("/api/db/tables")
    @ResponseBody
    public ResponseEntity<List<String>> getDbTables() {
        List<String> tables = jdbcTemplate.queryForList(
                "SELECT name FROM sqlite_master WHERE type='table' AND name NOT LIKE 'sqlite_%' ORDER BY name",
                String.class
        );
        return ResponseEntity.ok(tables);
    }

    @GetMapping("/api/db/table/{tableName}")
    @ResponseBody
    public ResponseEntity<?> getDbTableData(@PathVariable String tableName,
                                            @RequestParam(required = false) String where) {
        List<String> allowedTables = jdbcTemplate.queryForList(
                "SELECT name FROM sqlite_master WHERE type='table' AND name NOT LIKE 'sqlite_%'",
                String.class
        );
        if (!allowedTables.contains(tableName)) {
            return ResponseEntity.badRequest().body(Map.of("error", "Таблица не найдена"));
        }

        String sql = "SELECT * FROM \"" + tableName + "\"";
        if (where != null && !where.trim().isEmpty()) {
            String cleanWhere = where.trim();
            if (cleanWhere.contains(";") || cleanWhere.contains("--")
                    || cleanWhere.toUpperCase().matches(".*\\b(DROP|DELETE|UPDATE|INSERT|ALTER|ATTACH|PRAGMA)\\b.*")) {
                return ResponseEntity.badRequest().body(Map.of("error", "Недопустимое условие фильтрации"));
            }
            sql += " WHERE " + cleanWhere;
        }
        sql += " LIMIT 250";

        List<Map<String, Object>> rows;
        try {
            rows = jdbcTemplate.queryForList(sql);
        } catch (Exception e) {
            return ResponseEntity.badRequest().body(Map.of("error", "Ошибка SQL в фильтре: " + e.getMessage()));
        }

        if ("app_users".equalsIgnoreCase(tableName)) {
            rows.forEach(r -> {
                if (r.containsKey("password_hash")) r.put("password_hash", "••••••••");
                if (r.containsKey("password")) r.put("password", "••••••••");
            });
        }

        java.time.format.DateTimeFormatter dateFmt = java.time.format.DateTimeFormatter.ofPattern("dd.MM.yyyy");
        java.time.ZoneId mskZone = java.time.ZoneId.of("Europe/Moscow");
        rows.forEach(r -> {
            r.forEach((col, val) -> {
                if (val instanceof Number num && col.toLowerCase().contains("date")) {
                    long millis = num.longValue();
                    if (millis > 1_000_000_000_000L) {
                        java.time.LocalDate d = java.time.Instant.ofEpochMilli(millis).atZone(mskZone).toLocalDate();
                        r.put(col, d.format(dateFmt));
                    }
                }
            });
        });

        List<String> columns = new ArrayList<>();
        if (!rows.isEmpty()) {
            columns.addAll(rows.get(0).keySet());
        } else {
            jdbcTemplate.query("PRAGMA table_info(\"" + tableName + "\")", rs -> {
                columns.add(rs.getString("name"));
            });
        }

        return ResponseEntity.ok(Map.of(
                "table", tableName,
                "columns", columns,
                "rows", rows
        ));
    }


    /**
     * Собирает URL редиректа на главную страницу с сохранением номера страницы и параметров фильтрации.
     */
    private String buildRedirectUrl(int page, LocalDate fromDate, LocalDate toDate, boolean asc) {
        StringBuilder url = new StringBuilder("redirect:/?page=" + Math.max(0, page));
        if (fromDate != null) url.append("&fromDate=").append(fromDate);
        if (toDate != null) url.append("&toDate=").append(toDate);
        if (asc) url.append("&asc=true");
        return url.toString();
    }
}
