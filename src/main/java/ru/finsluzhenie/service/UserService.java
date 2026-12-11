package ru.finsluzhenie.service;

import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.finsluzhenie.config.ServiceTools;
import ru.finsluzhenie.model.AppUser;
import ru.finsluzhenie.model.UserRole;
import ru.finsluzhenie.repository.AppUserRepository;

import java.util.List;

/**
 * Сервис управления учётными записями пользователей системы «ФинСлужение».
 * <p>
 * Обеспечивает:
 * <ul>
 *   <li>Получение списка всех пользователей для раздела администрирования;</li>
 *   <li>Создание новых учётных записей (кассиров и пользователей отчётов) с BCrypt-хешированием пароля;</li>
 *   <li>Смену пароля любого пользователя с проверкой минимальной длины;</li>
 *   <li>Блокировку и разблокировку учётных записей с защитой от отключения последнего активного кассира;</li>
 *   <li>Удаление учётных записей с защитой от удаления единственного кассира и ведением аудит-лога.</li>
 * </ul>
 */
@Service
public class UserService {

    // Минимально допустимая длина пароля для защиты учётных записей
    private static final int MIN_PASSWORD_LENGTH = 6;

    // Репозиторий учётных записей пользователей
    private final AppUserRepository appUserRepo;
    // Кодировщик паролей Spring Security (BCrypt)
    private final PasswordEncoder passwordEncoder;
    // Сервис персонального аудит-логирования действий и ошибок
    private final ServiceTools serviceTools;

    /**
     * Конструктор внедрения зависимостей сервиса управления пользователями.
     *
     * @param appUserRepo     репозиторий пользователей
     * @param passwordEncoder кодировщик паролей (BCrypt)
     * @param serviceTools    инструмент персонального аудит-логирования
     */
    public UserService(AppUserRepository appUserRepo,
                       PasswordEncoder passwordEncoder,
                       ServiceTools serviceTools) {
        this.appUserRepo = appUserRepo;
        this.passwordEncoder = passwordEncoder;
        this.serviceTools = serviceTools;
    }

    /**
     * Возвращает список всех зарегистрированных пользователей, отсортированный по ID.
     *
     * @return неизменяемый или отсортированный список {@link AppUser} (никогда не {@code null})
     */
    public List<AppUser> getAllUsers() {
        return appUserRepo.findAllByOrderByIdAsc();
    }

    /**
     * Создаёт новую учётную запись пользователя в базе данных.
     *
     * @param username    логин нового пользователя (уникальный, без учёта регистра)
     * @param rawPassword открытый пароль (будет захеширован через BCrypt перед сохранением)
     * @param role        роль доступа ({@link UserRole#CASHIER} или {@link UserRole#REPORTER})
     * @throws IllegalArgumentException если логин пустой/занят, пароль слишком короткий или роль не указана
     */
    @Transactional
    public void createUser(String username, String rawPassword, UserRole role) {
        String cleanUsername = (username != null) ? username.trim() : "";
        if (cleanUsername.isEmpty() || cleanUsername.length() > 64) {
            serviceTools.log("Ошибка создания пользователя: некорректный логин «" + cleanUsername + "»");
            throw new IllegalArgumentException("Логин не может быть пустым и не должен превышать 64 символа.");
        }
        if (role == null) {
            serviceTools.log("Ошибка создания пользователя «" + cleanUsername + "»: не указана роль доступа.");
            throw new IllegalArgumentException("Необходимо выбрать роль пользователя.");
        }
        if (rawPassword == null || rawPassword.length() < MIN_PASSWORD_LENGTH) {
            serviceTools.log("Ошибка создания пользователя «" + cleanUsername + "»: пароль короче " + MIN_PASSWORD_LENGTH + " символов.");
            throw new IllegalArgumentException("Пароль должен содержать не менее " + MIN_PASSWORD_LENGTH + " символов.");
        }
        if (appUserRepo.existsByUsernameIgnoreCase(cleanUsername)) {
            serviceTools.log("Ошибка создания пользователя: логин «" + cleanUsername + "» уже занят.");
            throw new IllegalArgumentException("Пользователь с логином «" + cleanUsername + "» уже существует.");
        }

        AppUser user = new AppUser(cleanUsername, passwordEncoder.encode(rawPassword), role);
        appUserRepo.save(user);
        serviceTools.log("Создан новый пользователь ID=" + user.getId()
                + ": «" + cleanUsername + "» (роль: " + role.getTitle() + ")");
    }
    /**
     * Устанавливает новый пароль для указанного пользователя.
     *
     * @param userId         идентификатор пользователя в базе данных
     * @param newRawPassword новый открытый пароль (минимум 6 символов)
     * @throws IllegalArgumentException если пользователь не найден или новый пароль слишком короткий
     */
    @Transactional
    public void changePassword(Long userId, String newRawPassword) {
        if (newRawPassword == null || newRawPassword.length() < MIN_PASSWORD_LENGTH) {
            serviceTools.log("Ошибка смены пароля для пользователя ID=" + userId + ": пароль короче " + MIN_PASSWORD_LENGTH + " символов.");
            throw new IllegalArgumentException("Новый пароль должен содержать не менее " + MIN_PASSWORD_LENGTH + " символов.");
        }

        AppUser user = appUserRepo.findById(userId)
                .orElseThrow(() -> {
                    serviceTools.log("Ошибка смены пароля: пользователь с ID=" + userId + " не найден в базе данных.");
                    return new IllegalArgumentException("Пользователь с ID=" + userId + " не найден.");
                });

        user.setPasswordHash(passwordEncoder.encode(newRawPassword));
        appUserRepo.save(user);
        serviceTools.log("Изменён пароль пользователя ID=" + userId + " («" + user.getUsername() + "»)");
    }

    /**
     * Переключает статус активности учётной записи (включена / заблокирована).
     * Защищает систему от отключения последнего активного кассира.
     *
     * @param userId идентификатор пользователя
     * @throws IllegalArgumentException если пользователь не найден или является последним активным кассиром
     */
    @Transactional
    public void toggleUserEnabled(Long userId) {
        AppUser user = appUserRepo.findById(userId)
                .orElseThrow(() -> {
                    serviceTools.log("Ошибка изменения статуса: пользователь с ID=" + userId + " не найден в базе данных.");
                    return new IllegalArgumentException("Пользователь с ID=" + userId + " не найден.");
                });

        // Если пытаются заблокировать кассира — проверяем, останется ли в системе хотя бы один активный кассир
        if (user.isEnabled() && user.getRole() == UserRole.CASHIER) {
            long activeCashiers = appUserRepo.findAllByOrderByIdAsc().stream()
                    .filter(u -> u.isEnabled() && u.getRole() == UserRole.CASHIER)
                    .count();
            if (activeCashiers <= 1) {
                serviceTools.log("Отказ в блокировке пользователя «" + user.getUsername() + "»: нельзя отключить последнего активного кассира.");
                throw new IllegalArgumentException("Нельзя заблокировать единственного активного кассира!");
            }
        }

        boolean newState = !user.isEnabled();
        user.setEnabled(newState);
        appUserRepo.save(user);
        serviceTools.log((newState ? "Разблокирован" : "Заблокирован")
                + " пользователь ID=" + userId + " («" + user.getUsername() + "»)");
    }

    /**
     * Удаляет учётную запись пользователя из базы данных.
     * Защищает систему от удаления единственного кассира.
     *
     * @param userId идентификатор удаляемого пользователя
     * @throws IllegalArgumentException если пользователь не найден или является последним кассиром
     */
    @Transactional
    public void deleteUser(Long userId) {
        AppUser user = appUserRepo.findById(userId)
                .orElseThrow(() -> {
                    serviceTools.log("Ошибка удаления: пользователь с ID=" + userId + " не найден в базе данных.");
                    return new IllegalArgumentException("Пользователь с ID=" + userId + " не найден.");
                });

        if (user.getRole() == UserRole.CASHIER) {
            long totalCashiers = appUserRepo.findAllByOrderByIdAsc().stream()
                    .filter(u -> u.getRole() == UserRole.CASHIER)
                    .count();
            if (totalCashiers <= 1) {
                serviceTools.log("Отказ в удалении пользователя «" + user.getUsername() + "»: нельзя удалить единственного кассира.");
                throw new IllegalArgumentException("Нельзя удалить единственного кассира в системе!");
            }
        }

        appUserRepo.delete(user);
        serviceTools.log("Удалён пользователь ID=" + userId + " («" + user.getUsername() + "», роль: " + user.getRole().getTitle() + ")");
    }
}
