package ru.finsluzhenie.controller;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import ru.finsluzhenie.service.PeriodLockService;

import java.time.LocalDate;

/**
 * Веб-контроллер регламентного закрытия расчётных периодов.
 * Принимает HTTP-запросы на добавление и удаление закрытых интервалов (кварталов, месяцев, произвольных дат).
 */
@Controller
@RequestMapping("/period-closing")
public class PeriodClosingController {

    // Устаревший ключ одиночной даты закрытия (сохранён только для миграции на схему v5 в DataInitializer)
    public static final String LOCK_DATE_KEY = "PERIOD_LOCK_DATE";

    private final PeriodLockService periodLockService;

    public PeriodClosingController(PeriodLockService periodLockService) {
        this.periodLockService = periodLockService;
    }

    /**
     * Добавляет новый закрытый интервал дат (включительно).
     */
    @PostMapping("/add")
    public String addClosedPeriod(@RequestParam LocalDate startDate,
                                  @RequestParam LocalDate endDate,
                                  @RequestParam(required = false) String comment,
                                  RedirectAttributes ra) {
        try {
            String msg = periodLockService.addClosedPeriod(startDate, endDate, comment);
            ra.addFlashAttribute("successMsg", msg);
        } catch (IllegalArgumentException e) {
            ra.addFlashAttribute("errorMsg", e.getMessage());
        }
        return "redirect:/";
    }

    /**
     * Удаляет (открывает) выбранный закрытый период.
     */
    @PostMapping("/delete/{id}")
    public String deleteClosedPeriod(@PathVariable Long id, RedirectAttributes ra) {
        if (periodLockService.deleteClosedPeriod(id)) {
            ra.addFlashAttribute("successMsg", "Выбранный период открыт для редактирования.");
        }
        return "redirect:/";
    }
}
