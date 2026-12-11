package ru.finsluzhenie.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Сервис защиты от подбора паролей (Brute-Force Protection).
 * Отслеживает неудачные попытки входа по IP-адресу клиента в оперативной памяти
 * и временно блокирует доступ при превышении лимита ошибок.
 */
@Service
public class LoginAttemptService {

    // Максимальное количество неудачных попыток входа подряд до срабатывания блокировки
    @Value("${app.security.max-attempts:5}")
    private int maxAttempts;

    // Длительность блокировки IP-адреса в минутах (по умолчанию 4320 минут = 72 часа / 3 суток)
    @Value("${app.security.login-block-minutes:4320}")
    private int blockMinutes;

    // Время бездействия в минутах, после которого счетчик неудачных попыток обнуляется
    @Value("${app.security.reset-inactive-minutes:30}")
    private int resetInactiveMinutes;

    // Внутренняя структура для хранения статистики попыток конкретного IP
    private record AttemptInfo(int count, LocalDateTime lastAttempt, LocalDateTime blockedUntil) {}

    // Потокобезопасное хранилище попыток входа в разрезе IP-адресов
    private final Map<String, AttemptInfo> attempts = new ConcurrentHashMap<>();

    /**
     * Вызывается при успешной авторизации — очищает историю неудачных попыток для данного IP.
     */
    public void loginSucceeded(String ip) {
        attempts.remove(ip);
    }

    /**
     * Регистрирует неудачную попытку входа и при достижении maxAttempts устанавливает время блокировки.
     */
    public void loginFailed(String ip) {
        LocalDateTime now = LocalDateTime.now();
        AttemptInfo current = attempts.get(ip);

        // Сбрасываем счетчик, если срок прошлой блокировки уже истек или прошло resetInactiveMinutes минут бездействия
        if (current == null
                || (current.blockedUntil() != null && now.isAfter(current.blockedUntil()))
                || current.lastAttempt().plusMinutes(resetInactiveMinutes).isBefore(now)) {
            current = new AttemptInfo(0, now, null);
        }

        int newCount = current.count() + 1;
        LocalDateTime blockTime = (newCount >= maxAttempts)
                ? now.plusMinutes(blockMinutes)
                : null;

        attempts.put(ip, new AttemptInfo(newCount, now, blockTime));
    }

    /**
     * Проверяет, находится ли указанный IP-адрес под активной блокировкой прямо сейчас.
     */
    public boolean isBlocked(String ip) {
        AttemptInfo info = attempts.get(ip);
        if (info == null || info.blockedUntil() == null) {
            return false;
        }
        // Если время блокировки истекло — снимаем блокировку и удаляем запись
        if (LocalDateTime.now().isAfter(info.blockedUntil())) {
            attempts.remove(ip);
            return false;
        }
        return true;
    }

    /**
     * Возвращает количество оставшихся попыток входа для отображения предупреждения пользователю.
     */
    public int getRemainingAttempts(String ip) {
        AttemptInfo info = attempts.get(ip);
        if (info == null) {
            return maxAttempts;
        }
        LocalDateTime now = LocalDateTime.now();
        if ((info.blockedUntil() != null && now.isAfter(info.blockedUntil()))
                || info.lastAttempt().plusMinutes(resetInactiveMinutes).isBefore(now)) {
            attempts.remove(ip);
            return maxAttempts;
        }
        return Math.max(0, maxAttempts - info.count());
    }
}
