package ru.finsluzhenie.model;

import jakarta.persistence.*;

/**
 * Сущность учётной записи пользователя приложения (таблица {@code app_users} в SQLite).
 * <p>
 * Хранит уникальный логин, криптографический хеш пароля (BCrypt), назначенную роль доступа
 * и флаг активности учётной записи. Открытые пароли в базе данных никогда не сохраняются.
 */
@Entity
@Table(name = "app_users")
public class AppUser {

    /**
     * Уникальный первичный ключ пользователя в базе данных.
     */
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /**
     * Уникальный логин пользователя для входа в систему (регистронезависимый при поиске).
     */
    @Column(nullable = false, unique = true, length = 64)
    private String username;

    /**
     * Хеш пароля пользователя, сформированный алгоритмом BCrypt.
     */
    @Column(name = "password_hash", nullable = false, length = 120)
    private String passwordHash;

    /**
     * Роль пользователя, определяющая его права доступа в Spring Security и интерфейсе.
     */
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    private UserRole role;

    /**
     * Флаг активности учётной записи ({@code true} — вход разрешён, {@code false} — заблокирован).
     */
    @Column(nullable = false)
    private boolean enabled = true;

    /**
     * Конструктор по умолчанию, требуемый спецификацией JPA / Hibernate.
     */
    public AppUser() {
    }

    /**
     * Создаёт новую активную учётную запись пользователя с указанными параметрами.
     *
     * @param username     логин пользователя
     * @param passwordHash BCrypt-хеш пароля
     * @param role         роль пользователя ({@link UserRole})
     */
    public AppUser(String username, String passwordHash, UserRole role) {
        this.username = username;
        this.passwordHash = passwordHash;
        this.role = role;
        this.enabled = true;
    }

    public Long getId() {
        return id;
    }

    public String getUsername() {
        return username;
    }

    public void setUsername(String username) {
        this.username = username;
    }

    public String getPasswordHash() {
        return passwordHash;
    }

    public void setPasswordHash(String passwordHash) {
        this.passwordHash = passwordHash;
    }

    public UserRole getRole() {
        return role;
    }

    public void setRole(UserRole role) {
        this.role = role;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }
}
