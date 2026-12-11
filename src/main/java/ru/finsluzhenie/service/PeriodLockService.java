package ru.finsluzhenie.service;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.finsluzhenie.config.DataInitializer;
import ru.finsluzhenie.config.ServiceTools;
import ru.finsluzhenie.controller.PeriodClosingController;
import ru.finsluzhenie.model.SystemSetting;
import ru.finsluzhenie.repository.SystemSettingRepository;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;

/**
 * Сервис регламентного закрытия периодов и контроля совместимости схемы БД.
 * Отвечает за:
 * - установку и снятие даты запрета редактирования операций;
 * - проверку дат операций (запрет закрытых периодов и будущих дат);
 * - сверку фактической версии схемы БД с ожидаемой версией ПО.
 */
@Service
public class PeriodLockService {

    private static final DateTimeFormatter DATE_FMT = DateTimeFormatter.ofPattern("dd.MM.yyyy");
    private final SystemSettingRepository settingRepo;
    private final ServiceTools serviceTools;

    public PeriodLockService(SystemSettingRepository settingRepo, ServiceTools serviceTools) {
        this.settingRepo = settingRepo;
        this.serviceTools = serviceTools;
    }

    /**
     * Устанавливает дату закрытия периода в таблице system_settings (или снимает её, если передан null).
     */
    @Transactional
    public String setLockDate(LocalDate lockDate) {
        if (lockDate != null) {
            settingRepo.save(new SystemSetting(PeriodClosingController.LOCK_DATE_KEY, lockDate.toString()));
            String formatted = lockDate.format(DATE_FMT);
            serviceTools.log("Закрытие периода: установлена дата запрета редактирования по " + formatted + " включительно");
            return "Период закрыт по " + formatted + " включительно.";
        } else {
            settingRepo.deleteById(PeriodClosingController.LOCK_DATE_KEY);
            serviceTools.log("Закрытие периода: дата запрета редактирования снята (все периоды открыты)");
            return "Запрет редактирования периодов снят.";
        }
    }

    /**
     * Полностью снимает ограничение на редактирование периодов.
     */
    @Transactional
    public boolean clearLockDate() {
        if (settingRepo.existsById(PeriodClosingController.LOCK_DATE_KEY)) {
            settingRepo.deleteById(PeriodClosingController.LOCK_DATE_KEY);
            serviceTools.log("Закрытие периода: дата запрета редактирования снята (все периоды открыты)");
            return true;
        }
        return false;
    }

    /**
     * Считывает текущую дату закрытия периода из настроек БД (null, если все периоды открыты).
     */
    public LocalDate getLockDate() {
        return settingRepo.findById(PeriodClosingController.LOCK_DATE_KEY)
                .map(s -> {
                    try {
                        return LocalDate.parse(s.getValue());
                    } catch (Exception e) {
                        return null;
                    }
                })
                .orElse(null);
    }

    /**
     * Возвращает true, если указанная дата попадает в закрытый период (меньше или равна lockDate).
     */
    public boolean isDateLocked(LocalDate date) {
        LocalDate lockDate = getLockDate();
        return lockDate != null && date != null && !date.isAfter(lockDate);
    }

    /**
     * Формирует понятное сообщение об отказе при попытке изменить закрытый период.
     */
    public String getLockedMessage() {
        LocalDate lockDate = getLockDate();
        String formatted = (lockDate != null) ? lockDate.format(DATE_FMT) : "";
        return "Операция отклонена: период закрыт по " + formatted + " включительно.";
    }

    /**
     * Комплексная проверка даты перед сохранением операции: запрещает будущие даты и закрытый период.
     */
    public void validateDateAllowed(LocalDate date) {
        if (date != null && date.isAfter(LocalDate.now())) {
            throw new IllegalArgumentException("Нельзя указывать дату в будущем!");
        }
        if (isDateLocked(date)) {
            throw new IllegalArgumentException(getLockedMessage());
        }
    }

    /**
     * Возвращает фактическую версию схемы БД, записанную в файле базы данных.
     */
    public int getActualDbVersion() {
        String dbVersionStr = settingRepo.findById("db.schema.version")
                .map(SystemSetting::getValue)
                .orElse("1");
        try {
            return Integer.parseInt(dbVersionStr.trim());
        } catch (NumberFormatException ignored) {
            return 1;
        }
    }

    /**
     * Проверяет совместимость структуры файла БД с текущей версией программы.
     */
    public boolean isDbCompatible() {
        return getActualDbVersion() == DataInitializer.EXPECTED_DB_VERSION;
    }
}
