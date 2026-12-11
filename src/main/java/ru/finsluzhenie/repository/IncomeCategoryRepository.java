package ru.finsluzhenie.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import ru.finsluzhenie.model.IncomeCategory;
import java.util.List;

/**
 * Репозиторий доступа к данным справочника типов прихода (income_categories).
 * Обеспечивает выборку активных категорий поступлений и контроль уникальности названий.
 */
public interface IncomeCategoryRepository extends JpaRepository<IncomeCategory, Long> {

    // Возвращает список всех активных типов прихода в алфавитном порядке
    List<IncomeCategory> findByActiveTrueOrderByNameAsc();

    // Проверяет наличие дубликата типа прихода без учёта регистра букв
    boolean existsByNameIgnoreCase(String name);
}
