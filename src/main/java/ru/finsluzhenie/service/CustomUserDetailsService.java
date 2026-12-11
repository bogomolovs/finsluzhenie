package ru.finsluzhenie.service;

import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;
import ru.finsluzhenie.config.ServiceTools;
import ru.finsluzhenie.model.AppUser;
import ru.finsluzhenie.repository.AppUserRepository;

/**
 * Реализация стандартного интерфейса {@link UserDetailsService} для загрузки учётных записей из БД SQLite.
 * <p>
 * Вызывается Spring Security автоматически при каждой попытке входа пользователя через форму {@code /login}.
 * Проверяет существование логина, статус активности учётной записи и передаёт хеш пароля и роль
 * в контекст безопасности.
 */
@Service
public class CustomUserDetailsService implements UserDetailsService {

    // Репозиторий учётных записей пользователей в SQLite
    private final AppUserRepository appUserRepo;
    // Сервис персонального аудит-логирования для фиксации неудачных попыток входа
    private final ServiceTools serviceTools;

    /**
     * Конструктор внедрения зависимостей сервиса аутентификации.
     *
     * @param appUserRepo  репозиторий пользователей
     * @param serviceTools инструмент записи в персональный аудит-лог
     */
    public CustomUserDetailsService(AppUserRepository appUserRepo, ServiceTools serviceTools) {
        this.appUserRepo = appUserRepo;
        this.serviceTools = serviceTools;
    }

    /**
     * Загружает данные пользователя из таблицы {@code app_users} по введённому логину.
     *
     * @param username логин пользователя из формы авторизации
     * @return объект {@link UserDetails} с логином, BCrypt-хешем, ролью и флагом активности
     * @throws UsernameNotFoundException если пользователь с указанным логином не найден или логин пустой
     */
    @Override
    public UserDetails loadUserByUsername(String username) throws UsernameNotFoundException {
        String cleanUsername = (username != null) ? username.trim() : "";
        if (cleanUsername.isEmpty()) {
            serviceTools.log("Ошибка аутентификации: попытка входа с пустым именем пользователя.");
            throw new UsernameNotFoundException("Имя пользователя не может быть пустым.");
        }

        AppUser appUser = appUserRepo.findByUsernameIgnoreCase(cleanUsername)
                .orElseThrow(() -> {
                    serviceTools.log("Ошибка аутентификации: пользователь «" + cleanUsername + "» не найден в базе данных.");
                    return new UsernameNotFoundException("Пользователь «" + cleanUsername + "» не найден.");
                });

        // Формируем объект Spring Security (метод .roles(...) автоматически добавляет префикс ROLE_)
        return User.builder()
                .username(appUser.getUsername())
                .password(appUser.getPasswordHash())
                .roles(appUser.getRole().name())
                .disabled(!appUser.isEnabled())
                .build();
    }
}
