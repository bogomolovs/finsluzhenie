package ru.finsluzhenie.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import ru.finsluzhenie.model.IncomeCategory;

import java.util.List;
import java.util.Optional;

/**
 * Репозиторий доступа к данным справочника категорий и подкатегорий прихода (income_categories).
 */
public interface IncomeCategoryRepository extends JpaRepository<IncomeCategory, Long> {

    // Возвращает все активные записи в алфавитном порядке
    List<IncomeCategory> findByActiveTrueOrderByNameAsc();

    // Только активные родительские категории прихода (1-й уровень)
    List<IncomeCategory> findByParentIsNullAndActiveTrueOrderByNameAsc();

    // Только активные подкатегории прихода (2-й уровень)
    List<IncomeCategory> findByParentIsNotNullAndActiveTrueOrderByNameAsc();

    // Поиск категории 1-го уровня по имени без учёта регистра
    Optional<IncomeCategory> findByParentIsNullAndNameIgnoreCase(String name);

    // Поиск подкатегории по имени внутри конкретной родительской категории
    Optional<IncomeCategory> findByParent_IdAndNameIgnoreCase(Long parentId, String name);

    // Проверяет наличие дубликата типа прихода без учёта регистра букв
    boolean existsByNameIgnoreCase(String name);
}
