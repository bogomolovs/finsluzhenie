package ru.finsluzhenie.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import ru.finsluzhenie.model.BudgetGroup;

import java.util.List;
import java.util.Optional;

public interface BudgetGroupRepository extends JpaRepository<BudgetGroup, Long> {

    List<BudgetGroup> findByYearOrderByIdAsc(int year);

    Optional<BudgetGroup> findByYearAndNameIgnoreCase(int year, String name);

    boolean existsByYear(int year);
}
