package ru.finsluzhenie.config;

import org.springframework.stereotype.Service;
import java.io.IOException;
import java.nio.file.*;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;

/**
 * Системная утилита для ведения аудит-журнала действий пользователя (finsluzhenie.log).
 * Управляет включением/отключением записи логов через файл-флаг logging.enabled
 * и предоставляет чтение последних записей для просмотра в веб-интерфейсе.
 */
@Service
public class ServiceTools {

    // Файл-маркер в рабочей директории: если существует — логирование активно
    private static final Path FLAG_FILE = Path.of("logging.enabled");
    // Основной текстовый файл журнала событий
    private static final Path LOG_FILE = Path.of("finsluzhenie.log");
    // Формат даты и времени для каждой строки лога
    private static final DateTimeFormatter FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    /**
     * Проверяет, включена ли в данный момент запись событий в лог-файл.
     */
    public boolean isLoggingEnabled() {
        return Files.exists(FLAG_FILE);
    }

    /**
     * Включает или выключает ведение лога и фиксирует сам факт переключения в журнале.
     */
    public void setLoggingEnabled(boolean enabled) {
        try {
            if (enabled) {
                if (!Files.exists(FLAG_FILE)) {
                    Files.writeString(FLAG_FILE, "enabled");
                }
                writeLogForce("Логирование ВКЛЮЧЕНО");
            } else {
                writeLogForce("Логирование ВЫКЛЮЧЕНО");
                Files.deleteIfExists(FLAG_FILE);
            }
        } catch (IOException ignored) {}
    }

    /**
     * Записывает событие в журнал, если логирование включено пользователем.
     */
    public void log(String message) {
        if (isLoggingEnabled()) {
            writeLogForce(message);
        }
    }

    /**
     * Принудительно дописывает строку с отметкой времени в конец файла finsluzhenie.log.
     */
    private void writeLogForce(String message) {
        String line = "[" + LocalDateTime.now().format(FMT) + "] " + message + System.lineSeparator();
        try {
            Files.writeString(LOG_FILE, line,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException ignored) {}
    }

    /**
     * Возвращает последние N строк лога в обратном порядке (свежие записи сверху) для модального окна.
     */
    public List<String> getLastLogs(int limit) {
        if (!Files.exists(LOG_FILE)) {
            return List.of("Лог-файл пока пуст.");
        }
        try {
            List<String> all = Files.readAllLines(LOG_FILE);
            if (all.isEmpty()) return List.of("Лог-файл пока пуст.");
            int start = Math.max(0, all.size() - limit);
            List<String> recent = new ArrayList<>(all.subList(start, all.size()));
            Collections.reverse(recent); // Новые записи сверху
            return recent;
        } catch (IOException e) {
            return List.of("Ошибка чтения лога.");
        }
    }
}
