package ru.finsluzhenie.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import ru.finsluzhenie.model.ExpenseCategory;
import java.util.List;

/**
 * Репозиторий доступа к данным справочника категорий расходов (expense_categories).
 * Использует механизм Spring Data JPA для автоматической генерации SQL-запросов по именам методов.
 */
public interface ExpenseCategoryRepository extends JpaRepository<ExpenseCategory, Long> {

    // Возвращает список всех активных типов трат, отсортированный по алфавиту
    List<ExpenseCategory> findByActiveTrueOrderByNameAsc();

    // Проверяет существование категории с таким названием без учёта регистра (защита от дубликатов)
    boolean existsByNameIgnoreCase(String name);
}
