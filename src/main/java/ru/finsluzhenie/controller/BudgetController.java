package ru.finsluzhenie.controller;

import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import ru.finsluzhenie.config.ServiceTools;
import ru.finsluzhenie.service.BudgetService;
import ru.finsluzhenie.service.CategoryService;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Collections;
import java.util.List;
import java.util.stream.IntStream;

/**
 * Веб-контроллер модуля планирования и контроля годовых бюджетных лимитов (/budget).
 * <p>
 * Просмотр страницы доступен всем авторизованным пользователям.
 * Все операции изменения данных (POST) защищены Spring Security и доступны только роли {@code CASHIER}.
 */
@Controller
@RequestMapping("/budget")
public class BudgetController {

    private final BudgetService budgetService;
    private final CategoryService categoryService;
    private final ServiceTools serviceTools;

    public BudgetController(BudgetService budgetService,
                            CategoryService categoryService,
                            ServiceTools serviceTools) {
        this.budgetService = budgetService;
        this.categoryService = categoryService;
        this.serviceTools = serviceTools;
    }

    /**
     * Отображает главную страницу контроля лимитов за выбранный календарный год.
     *
     * @param year  необязательный параметр года (если не указан — используется текущий год)
     * @param model модель представления Thymeleaf
     * @return имя шаблона {@code "budget"}
     */
    @GetMapping
    public String budgetPage(@RequestParam(required = false) Integer year,
                             @RequestParam(defaultValue = "false") boolean load,
                             Model model) {
        int currentYear = LocalDate.now().getYear();
        int selectedYear = (year != null && year >= 2000 && year <= 2100) ? year : currentYear;

        List<Integer> availableYears = IntStream.rangeClosed(2025, currentYear + 10)
                .boxed()
                .toList();

        boolean isPastYear = selectedYear < currentYear;
        // Для текущего и будущих лет данные грузятся сразу; для прошлых лет — только по нажатию кнопки «Подгрузить»
        boolean isDataLoaded = !isPastYear || load;

        model.addAttribute("currentYear", currentYear);
        model.addAttribute("selectedYear", selectedYear);
        model.addAttribute("availableYears", availableYears);
        model.addAttribute("isPastYear", isPastYear);
        model.addAttribute("isDataLoaded", isDataLoaded);
        model.addAttribute("groups", isDataLoaded ? budgetService.getYearBudgetCards(selectedYear) : Collections.emptyList());
        model.addAttribute("categories", categoryService.getActiveExpenseCategoriesWithoutAdvance());
        return "budget";
    }

    /**
     * Обрабатывает создание новой контрольной проекции (#Д) на выбранный год (#Б).
     */
    @PostMapping("/add")
    public String addGroup(@RequestParam int year,
                           @RequestParam String name,
                           @RequestParam BigDecimal limitAmount,
                           @RequestParam(required = false) List<Long> categoryIds,
                           RedirectAttributes ra) {
        try {
            List<Long> safeCategoryIds = (categoryIds != null) ? categoryIds : Collections.emptyList();
            budgetService.createGroup(year, name, limitAmount, safeCategoryIds);
            ra.addFlashAttribute("successMsg", "Проекция «" + name.trim() + "» добавлена.");
        } catch (IllegalArgumentException e) {
            ra.addFlashAttribute("errorMsg", e.getMessage());
        } catch (Exception e) {
            serviceTools.log("Непредвиденная ошибка при создании бюджетной проекции: " + e.getMessage());
            ra.addFlashAttribute("errorMsg", "Не удалось добавить проекцию. Проверьте корректность данных.");
        }
        return "redirect:/budget?year=" + year;
    }

    /**
     * Обрабатывает редактирование существующей контрольной проекции (#Д).
     */
    @PostMapping("/edit/{id}")
    public String editGroup(@PathVariable Long id,
                            @RequestParam int year,
                            @RequestParam String name,
                            @RequestParam BigDecimal limitAmount,
                            @RequestParam(required = false) List<Long> categoryIds,
                            RedirectAttributes ra) {
        try {
            List<Long> safeCategoryIds = (categoryIds != null) ? categoryIds : Collections.emptyList();
            budgetService.updateGroup(id, name, limitAmount, safeCategoryIds);
            ra.addFlashAttribute("successMsg", "Проекция «" + name.trim() + "» обновлена.");
        } catch (IllegalArgumentException e) {
            ra.addFlashAttribute("errorMsg", e.getMessage());
        } catch (Exception e) {
            serviceTools.log("Непредвиденная ошибка при редактировании проекции ID=" + id + ": " + e.getMessage());
            ra.addFlashAttribute("errorMsg", "Не удалось сохранить изменения проекции.");
        }
        return "redirect:/budget?year=" + year;
    }

    /**
     * Обрабатывает удаление контрольной проекции.
     */
    @PostMapping("/delete/{id}")
    public String deleteGroup(@PathVariable Long id,
                              @RequestParam int year,
                              RedirectAttributes ra) {
        try {
            budgetService.deleteGroup(id);
            ra.addFlashAttribute("successMsg", "Проекция удалена.");
        } catch (IllegalArgumentException e) {
            ra.addFlashAttribute("errorMsg", e.getMessage());
        } catch (Exception e) {
            serviceTools.log("Непредвиденная ошибка при удалении проекции ID=" + id + ": " + e.getMessage());
            ra.addFlashAttribute("errorMsg", "Не удалось удалить проекцию.");
        }
        return "redirect:/budget?year=" + year;
    }

    /**
     * Копирует настройки всех проекций с прошлого года на выбранный год.
     */
    @PostMapping("/copy-prev")
    public String copyFromPrevYear(@RequestParam int year, RedirectAttributes ra) {
        try {
            int count = budgetService.copyFromPreviousYear(year);
            ra.addFlashAttribute("successMsg", "Скопировано проекций из " + (year - 1) + " года: " + count + " шт.");
        } catch (IllegalArgumentException e) {
            ra.addFlashAttribute("errorMsg", e.getMessage());
        } catch (Exception e) {
            serviceTools.log("Непредвиденная ошибка при копировании проекций на " + year + " г.: " + e.getMessage());
            ra.addFlashAttribute("errorMsg", "Не удалось скопировать проекции с прошлого года.");
        }
        return "redirect:/budget?year=" + year;
    }
}
