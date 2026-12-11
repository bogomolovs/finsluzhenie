package ru.finsluzhenie.controller;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import ru.finsluzhenie.service.PeriodLockService;

import java.time.LocalDate;

/**
 * Веб-контроллер регламентного закрытия расчётного периода.
 * Принимает HTTP-запросы на установку и снятие даты запрета редактирования операций
 * и делегирует выполнение в сервис PeriodLockService.
 */
@Controller
@RequestMapping("/period-closing")
public class PeriodClosingController {

    // Ключ хранения даты закрытия периода в таблице system_settings
    public static final String LOCK_DATE_KEY = "PERIOD_LOCK_DATE";

    private final PeriodLockService periodLockService;

    public PeriodClosingController(PeriodLockService periodLockService) {
        this.periodLockService = periodLockService;
    }

    /**
     * Устанавливает дату закрытия периода (включительно) или снимает блокировку, если дата не передана.
     */
    @PostMapping("/set")
    public String setLockDate(@RequestParam(required = false) LocalDate lockDate, RedirectAttributes ra) {
        String msg = periodLockService.setLockDate(lockDate);
        ra.addFlashAttribute("successMsg", msg);
        return "redirect:/";
    }

    /**
     * Полностью снимает ограничение на редактирование прошлых периодов.
     */
    @PostMapping("/clear")
    public String clearLockDate(RedirectAttributes ra) {
        if (periodLockService.clearLockDate()) {
            ra.addFlashAttribute("successMsg", "Запрет редактирования периодов снят.");
        }
        return "redirect:/";
    }
}
