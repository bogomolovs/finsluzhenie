package ru.finsluzhenie.controller;

import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import ru.finsluzhenie.model.SystemSetting;
import ru.finsluzhenie.repository.SystemSettingRepository;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * REST-контроллер сохранения и загрузки персональных настроек интерфейса пользователя.
 * <p>
 * Позволяет запоминать пользовательскую ширину столбцов «Журнала операций» в привязке
 * к конкретной учётной записи и типу клиентского приложения ({@code desktop}, {@code mobile}, {@code pwa}).
 * Настройки сохраняются в таблице {@code system_settings} без изменения схемы базы данных.
 */
@RestController
@RequestMapping("/api/ui")
public class UiPreferencesController {

    private static final String KEY_PREFIX = "journal.col.widths.";
    private static final Set<String> ALLOWED_DEVICES = Set.of("desktop", "mobile", "pwa");

    private final SystemSettingRepository settingRepository;

    /**
     * Конструктор внедрения зависимостей контроллера настроек интерфейса.
     *
     * @param settingRepository репозиторий системных настроек
     */
    public UiPreferencesController(SystemSettingRepository settingRepository) {
        this.settingRepository = settingRepository;
    }

    /**
     * Формирует безопасный ключ настройки для пары «пользователь — устройство».
     *
     * @param auth   объект аутентификации текущего пользователя
     * @param device идентификатор типа приложения ({@code desktop}, {@code mobile} или {@code pwa})
     * @return нормализованный строковый ключ для таблицы {@code system_settings}
     */
    private String buildKey(Authentication auth, String device) {
        String rawUser = (auth != null && auth.getName() != null) ? auth.getName().trim().toLowerCase(Locale.ROOT) : "default";
        String cleanUser = rawUser.replaceAll("[^a-z0-9_.-]", "_");
        String cleanDevice = (device != null && ALLOWED_DEVICES.contains(device.toLowerCase(Locale.ROOT)))
                ? device.toLowerCase(Locale.ROOT)
                : "desktop";
        return KEY_PREFIX + cleanUser + "." + cleanDevice;
    }

    /**
     * Возвращает сохранённые ширины столбцов журнала для текущего пользователя и устройства.
     *
     * @param device тип устройства/приложения ({@code desktop}, {@code mobile}, {@code pwa})
     * @param auth   текущий аутентифицированный пользователь
     * @return JSON-объект с массивом ширин {@code widths} (пустой список, если настройки ещё не задавались)
     */
    @GetMapping("/journal-columns")
    public ResponseEntity<Map<String, Object>> getJournalColumns(
            @RequestParam(defaultValue = "desktop") String device,
            Authentication auth) {
        String key = buildKey(auth, device);
        String saved = settingRepository.findById(key)
                .map(SystemSetting::getValue)
                .orElse("");

        List<Integer> widths = saved.isBlank()
                ? List.of()
                : java.util.Arrays.stream(saved.split(","))
                .map(String::trim)
                .filter(s -> s.matches("\\d{2,4}"))
                .map(Integer::parseInt)
                .toList();

        return ResponseEntity.ok(Map.of("widths", widths));
    }

    /**
     * Сохраняет или сбрасывает пользовательскую ширину столбцов журнала в базе данных.
     *
     * @param device  тип устройства/приложения ({@code desktop}, {@code mobile}, {@code pwa})
     * @param widths  список ширин столбцов в пикселях (пустой список — сброс к значениям по умолчанию)
     * @param auth    текущий аутентифицированный пользователь
     * @return JSON-подтверждение сохранения
     */
    @PostMapping("/journal-columns")
    public ResponseEntity<Map<String, Object>> saveJournalColumns(
            @RequestParam(defaultValue = "desktop") String device,
            @RequestBody(required = false) List<Integer> widths,
            Authentication auth) {
        String key = buildKey(auth, device);
        if (widths == null || widths.isEmpty()) {
            settingRepository.findById(key).ifPresent(settingRepository::delete);
            return ResponseEntity.ok(Map.of("saved", true, "reset", true));
        }

        String serialized = widths.stream()
                .map(w -> Math.max(45, Math.min(900, w)))
                .map(String::valueOf)
                .reduce((a, b) -> a + "," + b)
                .orElse("");

        settingRepository.save(new SystemSetting(key, serialized));
        return ResponseEntity.ok(Map.of("saved", true));
    }
}
