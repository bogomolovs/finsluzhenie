package ru.finsluzhenie.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import ru.finsluzhenie.model.SystemSetting;

/**
 * Репозиторий доступа к таблице системных настроек (system_settings).
 * Позволяет сохранять и считывать служебные параметры приложения (дату закрытия периода, версию схемы БД) по строковому ключу.
 */
public interface SystemSettingRepository extends JpaRepository<SystemSetting, String> {
}
