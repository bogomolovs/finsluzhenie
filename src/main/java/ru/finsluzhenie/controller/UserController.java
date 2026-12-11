package ru.finsluzhenie.controller;

import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.*;
import ru.finsluzhenie.model.UserRole;
import ru.finsluzhenie.service.UserService;

import java.util.List;

/**
 * Веб-контроллер управления учётными записями пользователей системы «ФинСлужение».
 * <p>
 * Доступен исключительно пользователям с ролью {@code CASHIER} (настроено в {@code SecurityConfig}).
 * Обрабатывает AJAX-запросы (JSON) из модального окна «Управление пользователями» без перезагрузки страницы:
 * создание учётных записей, смену паролей, блокировку/разблокировку и удаление пользователей.
 */
@Controller
@RequestMapping("/service/users")
public class UserController {

    /**
     * Безопасная DTO-структура для передачи данных пользователя в JSON (без передачи хеша пароля).
     *
     * @param id        уникальный идентификатор пользователя
     * @param username  логин пользователя
     * @param roleTitle отображаемое название роли доступа
     * @param enabled   статус активности учётной записи
     */
    public record UserItemDto(Long id, String username, String roleTitle, boolean enabled) {}

    /**
     * Стандартизированный JSON-ответ для всех операций управления пользователями.
     *
     * @param success признак успешного выполнения операции ({@code true} / {@code false})
     * @param message текстовое уведомление для отображения пользователю (никогда не {@code null})
     * @param users   актуальный отсортированный список пользователей (никогда не {@code null})
     */
    public record UserActionResponse(boolean success, String message, List<UserItemDto> users) {}

    // Сервис бизнес-логики управления учётными записями пользователей
    private final UserService userService;

    /**
     * Конструктор внедрения зависимостей контроллера пользователей.
     *
     * @param userService сервис управления пользователями
     */
    public UserController(UserService userService) {
        this.userService = userService;
    }

    /**
     * Формирует актуальный список безопасных DTO-объектов пользователей из базы данных.
     *
     * @return список {@link UserItemDto} (никогда не {@code null})
     */
    private List<UserItemDto> buildUserDtoList() {
        return userService.getAllUsers().stream()
                .map(u -> new UserItemDto(
                        u.getId(),
                        u.getUsername() != null ? u.getUsername() : "",
                        u.getRole() != null ? u.getRole().getTitle() : "",
                        u.isEnabled()
                ))
                .toList();
    }

    /**
     * Создаёт новую учётную запись пользователя и возвращает обновлённый список в формате JSON.
     *
     * @param username логин нового пользователя
     * @param password открытый пароль (минимум 6 символов)
     * @param role     выбранная роль доступа ({@link UserRole})
     * @return JSON-ответ {@link UserActionResponse} со статусом операции и актуальным списком
     */
    @PostMapping("/add")
    @ResponseBody
    public ResponseEntity<UserActionResponse> addUser(@RequestParam String username,
                                                      @RequestParam String password,
                                                      @RequestParam UserRole role) {
        try {
            String cleanName = (username != null) ? username.trim() : "";
            userService.createUser(cleanName, password, role);
            return ResponseEntity.ok(new UserActionResponse(
                    true,
                    "Пользователь «" + cleanName + "» (" + role.getTitle() + ") успешно создан.",
                    buildUserDtoList()
            ));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(new UserActionResponse(
                    false,
                    e.getMessage() != null ? e.getMessage() : "Ошибка создания пользователя.",
                    buildUserDtoList()
            ));
        }
    }
    /**
     * Устанавливает новый пароль для существующей учётной записи пользователя и возвращает JSON-ответ.
     *
     * @param id          идентификатор пользователя в БД
     * @param newPassword новый открытый пароль (минимум 6 символов)
     * @return JSON-ответ {@link UserActionResponse} со статусом операции и актуальным списком
     */
    @PostMapping("/{id}/password")
    @ResponseBody
    public ResponseEntity<UserActionResponse> changePassword(@PathVariable Long id,
                                                             @RequestParam String newPassword) {
        try {
            userService.changePassword(id, newPassword);
            return ResponseEntity.ok(new UserActionResponse(
                    true,
                    "Пароль пользователя успешно обновлён.",
                    buildUserDtoList()
            ));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(new UserActionResponse(
                    false,
                    e.getMessage() != null ? e.getMessage() : "Ошибка смены пароля.",
                    buildUserDtoList()
            ));
        }
    }

    /**
     * Переключает активность учётной записи (блокирует или разблокирует вход) и возвращает JSON-ответ.
     *
     * @param id идентификатор пользователя в БД
     * @return JSON-ответ {@link UserActionResponse} со статусом операции и актуальным списком
     */
    @PostMapping("/{id}/toggle")
    @ResponseBody
    public ResponseEntity<UserActionResponse> toggleUser(@PathVariable Long id) {
        try {
            userService.toggleUserEnabled(id);
            return ResponseEntity.ok(new UserActionResponse(
                    true,
                    "Статус учётной записи изменён.",
                    buildUserDtoList()
            ));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(new UserActionResponse(
                    false,
                    e.getMessage() != null ? e.getMessage() : "Ошибка изменения статуса пользователя.",
                    buildUserDtoList()
            ));
        }
    }

    /**
     * Удаляет учётную запись пользователя из базы данных и возвращает обновлённый список в JSON.
     *
     * @param id идентификатор удаляемого пользователя
     * @return JSON-ответ {@link UserActionResponse} со статусом операции и актуальным списком
     */
    @PostMapping("/{id}/delete")
    @ResponseBody
    public ResponseEntity<UserActionResponse> deleteUser(@PathVariable Long id) {
        try {
            userService.deleteUser(id);
            return ResponseEntity.ok(new UserActionResponse(
                    true,
                    "Учётная запись пользователя удалена.",
                    buildUserDtoList()
            ));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(new UserActionResponse(
                    false,
                    e.getMessage() != null ? e.getMessage() : "Ошибка удаления пользователя.",
                    buildUserDtoList()
            ));
        }
    }
}
