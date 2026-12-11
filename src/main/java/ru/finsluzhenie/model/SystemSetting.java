package ru.finsluzhenie.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * Сущность системных параметров приложения в формате «ключ — значение».
 * Хранится в таблице system_settings и используется для сохранения служебных настроек:
 * - даты закрытия расчётного периода (PERIOD_LOCK_DATE);
 * - текущей версии схемы базы данных (db.schema.version).
 */
@Entity
@Table(name = "system_settings")
public class SystemSetting {

    // Уникальный строковый ключ параметра (первичный ключ таблицы)
    @Id
    @Column(name = "setting_key", length = 100)
    private String key;

    // Строковое значение параметра
    @Column(name = "setting_value", length = 500)
    private String value;

    public SystemSetting() {}

    public SystemSetting(String key, String value) {
        this.key = key;
        this.value = value;
    }

    public String getKey() { return key; }
    public void setKey(String key) { this.key = key; }

    public String getValue() { return value; }
    public void setValue(String value) { this.value = value; }
}
