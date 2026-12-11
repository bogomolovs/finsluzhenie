package ru.finsluzhenie.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import ru.finsluzhenie.model.AppUser;

import java.util.List;
import java.util.Optional;

/**
 * Репозиторий доступа к учётным записям пользователей (таблица {@code app_users}).
 * <p>
 * Обеспечивает поиск пользователей при аутентификации, проверку уникальности логинов
 * и выборку отсортированного списка учётных записей для панели управления.
 */
public interface AppUserRepository extends JpaRepository<AppUser, Long> {

    /**
     * Ищет пользователя по логину без учёта регистра символов.
     *
     * @param username логин пользователя, введённый в форме входа
     * @return {@link Optional} с найденным пользователем или пустой {@link Optional}
     */
    Optional<AppUser> findByUsernameIgnoreCase(String username);

    /**
     * Проверяет, существует ли уже пользователь с таким логином (без учёта регистра).
     *
     * @param username проверяемый логин
     * @return {@code true}, если логин уже занят
     */
    boolean existsByUsernameIgnoreCase(String username);

    /**
     * Возвращает список всех пользователей системы, отсортированный по возрастанию ID.
     *
     * @return список всех сущностей {@link AppUser}
     */
    List<AppUser> findAllByOrderByIdAsc();
}
