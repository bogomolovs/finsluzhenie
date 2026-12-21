package ru.finsluzhenie.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import ru.finsluzhenie.model.ExpenseCategory;

import java.util.List;
import java.util.Optional;

public interface ExpenseCategoryRepository extends JpaRepository<ExpenseCategory, Long> {

    List<ExpenseCategory> findByActiveTrueOrderByNameAsc();

    // Только категории 1-го уровня (без родителя)
    List<ExpenseCategory> findByParentIsNullAndActiveTrueOrderByNameAsc();

    // Активные подкатегории конкретной категории
    List<ExpenseCategory> findByParentIdAndActiveTrueOrderByNameAsc(Long parentId);

    // Все активные подкатегории
    List<ExpenseCategory> findByParentIsNotNullAndActiveTrueOrderByNameAsc();

    // Поиск категории 1-го уровня по имени
    Optional<ExpenseCategory> findByParentIsNullAndNameIgnoreCase(String name);

    // Поиск подкатегории по имени внутри конкретной родительской категории
    Optional<ExpenseCategory> findByParent_IdAndNameIgnoreCase(Long parentId, String name);


    Optional<ExpenseCategory> findByNameIgnoreCase(String name);
}
