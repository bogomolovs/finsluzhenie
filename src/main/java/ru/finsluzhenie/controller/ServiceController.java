package ru.finsluzhenie.controller;

import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import ru.finsluzhenie.service.MaintenanceService;

import java.io.IOException;
import java.math.BigDecimal;
import java.util.List;

import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import ru.finsluzhenie.service.WeeklyReportScheduler;

/**
 * Веб-контроллер сервисного обслуживания и администрирования.
 * Отвечает за HTTP-обработку инструментов из модального окна «Сервис»:
 * - скачивание зашифрованного ZIP-бэкапа и восстановление БД из архива;
 * - управление аудит-логом, его просмотр и выгрузку;
 * - ввод начальных остатков на 1-е число выбранного месяца;
 * - загрузку и транзакционное выполнение пакетных .sql-скриптов.
 */
@Controller
@RequestMapping("/service")
public class ServiceController {

    private final MaintenanceService maintenanceService;
    private final WeeklyReportScheduler weeklyReportScheduler;

    public ServiceController(MaintenanceService maintenanceService,
                             WeeklyReportScheduler weeklyReportScheduler) {
        this.maintenanceService = maintenanceService;
        this.weeklyReportScheduler = weeklyReportScheduler;
    }

    /**
     * Запускает ручную отправку актуального отчёта о состоянии средств в закрытый Telegram-канал
     * по нажатию кнопки на главной странице и возвращает пользователя обратно с уведомлением о результате.
     *
     * @param ra объект для передачи одноразового флеш-сообщения (успех или ошибка) после редиректа
     * @return перенаправление на главную страницу приложения ({@code redirect:/})
     */
    @PostMapping("/telegram-report")
    public String sendTelegramReportNow(RedirectAttributes ra) {
        try {
            weeklyReportScheduler.sendWeeklyBalanceReport();
            ra.addFlashAttribute("successMsg", "✅ Отчёт о состоянии средств отправлен в Telegram-канал.");
        } catch (Exception e) {
            ra.addFlashAttribute("errorMsg", "❌ Ошибка отправки отчёта в Telegram: " + e.getMessage());
        }
        return "redirect:/";
    }


    /**
     * Формирует и отправляет пользователю зашифрованный AES-256 ZIP-архив базы данных.
     */
    @GetMapping("/backup")
    public void downloadBackup(HttpServletResponse response) throws IOException {
        try {
            MaintenanceService.BackupArchive archive = maintenanceService.createEncryptedBackup();
            response.setContentType("application/zip");
            response.setHeader("Content-Disposition", "attachment; filename=\"" + archive.filename() + "\"");
            response.getOutputStream().write(archive.bytes());
        } catch (IllegalStateException e) {
            response.sendError(404, e.getMessage());
        }
    }
    /**
     * Формирует и отдаёт на скачивание полный SQL-дамп базы данных в формате MySQL / MariaDB.
     * Доступен только пользователям с ролью {@code CASHIER}.
     *
     * @return HTTP-ответ с прикреплённым {@code .sql}-файлом в кодировке UTF-8
     *         или статус {@code 500 Internal Server Error} при сбое чтения БД
     */
    @GetMapping("/export-mysql")
    public ResponseEntity<byte[]> exportMysql() {
        try {
            MaintenanceService.BackupArchive sqlDump = maintenanceService.exportToMysqlSql();
            return ResponseEntity.ok()
                    .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + sqlDump.filename() + "\"")
                    .contentType(MediaType.parseMediaType("application/sql; charset=UTF-8"))
                    .body(sqlDump.bytes());
        } catch (Exception e) {
            return ResponseEntity.internalServerError().build();
        }
    }

    /**
     * Включает или отключает запись событий в файл finsluzhenie.log.
     */
    @PostMapping("/logging")
    public String toggleLogging(@RequestParam(defaultValue = "false") boolean enabled, RedirectAttributes ra) {
        maintenanceService.setLoggingEnabled(enabled);
        ra.addFlashAttribute("successMsg", "Сервис: логирование " + (enabled ? "включено (файл finsluzhenie.log)" : "выключено"));
        return "redirect:/";
    }

    /**
     * Отдаёт полный текстовый файл аудит-журнала на скачивание.
     */
    @GetMapping("/log/download")
    public void downloadLog(HttpServletResponse response) throws IOException {
        try {
            byte[] bytes = maintenanceService.readLogFile();
            response.setContentType("text/plain; charset=UTF-8");
            response.setHeader("Content-Disposition", "attachment; filename=\"finsluzhenie.log\"");
            response.getOutputStream().write(bytes);
        } catch (IllegalStateException e) {
            response.sendError(404, e.getMessage());
        }
    }

    /**
     * Возвращает JSON-список последних 20 строк лога для быстрого просмотра во всплывающем окне.
     */
    @GetMapping("/log/recent")
    @ResponseBody
    public List<String> getRecentLogs() {
        return maintenanceService.getRecentLogs(20);
    }

    /**
     * Сохраняет начальные входящие остатки (Нал / Безнал) на 1-е число выбранного месяца и года.
     */
    @PostMapping("/opening-balance")
    public String setOpeningBalance(@RequestParam(defaultValue = "0") BigDecimal cashAmount,
                                    @RequestParam(defaultValue = "0") BigDecimal nonCashAmount,
                                    @RequestParam int monthNum,
                                    @RequestParam int yearNum,
                                    RedirectAttributes ra) {
        try {
            String periodLabel = maintenanceService.setOpeningBalance(cashAmount, nonCashAmount, monthNum, yearNum);
            ra.addFlashAttribute("successMsg", "Начальные остатки на " + periodLabel + " сохранены.");
        } catch (IllegalArgumentException e) {
            ra.addFlashAttribute("serviceError", e.getMessage());
        }
        return "redirect:/";
    }

    /**
     * Принимает загруженный ZIP-бэкап и восстанавливает из него таблицы базы данных.
     */
    @PostMapping("/restore")
    public String restoreBackup(@RequestParam("file") MultipartFile file, RedirectAttributes ra) {
        if (file == null || file.isEmpty()) {
            ra.addFlashAttribute("serviceError", "Выберите ZIP-файл резервной копии.");
            return "redirect:/";
        }
        try {
            maintenanceService.restoreFromBackup(file.getInputStream(), file.getOriginalFilename());
            ra.addFlashAttribute("serviceSuccess", "Данные успешно восстановлены из резервной копии!");
        } catch (IllegalArgumentException e) {
            ra.addFlashAttribute("serviceError", e.getMessage());
        } catch (Exception e) {
            ra.addFlashAttribute("serviceError", "Не удалось восстановить копию (проверьте файл и ключ шифрования): " + e.getMessage());
        }
        return "redirect:/";
    }

    /**
     * Принимает загруженный .sql-скрипт и выполняет его в единой транзакции.
     */
    @PostMapping("/execute-sql")
    public String executeSqlScript(@RequestParam("sqlFile") MultipartFile sqlFile, RedirectAttributes ra) {
        if (sqlFile == null || sqlFile.isEmpty()) {
            ra.addFlashAttribute("serviceError", "Выберите .sql файл со скриптом для загрузки.");
            return "redirect:/";
        }
        String fileName = sqlFile.getOriginalFilename();
        if (fileName == null || !fileName.toLowerCase().endsWith(".sql")) {
            ra.addFlashAttribute("serviceError", "Поддерживаются только файлы с расширением .sql");
            return "redirect:/";
        }
        try {
            maintenanceService.executeSqlScript(sqlFile.getInputStream(), fileName);
            ra.addFlashAttribute("serviceSuccess", "SQL-скрипт «" + fileName + "» успешно выполнен!");
        } catch (Exception e) {
            ra.addFlashAttribute("serviceError", "Ошибка выполнения SQL-скрипта: " + e.getMessage());
        }
        return "redirect:/";
    }
}
