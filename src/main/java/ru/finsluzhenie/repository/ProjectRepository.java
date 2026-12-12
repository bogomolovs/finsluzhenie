package ru.finsluzhenie.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import ru.finsluzhenie.model.Project;

import java.util.List;
import java.util.Optional;

/**
 * Репозиторий для работы со справочником проектов ({@link Project}).
 */
public interface ProjectRepository extends JpaRepository<Project, Long> {

    /**
     * Возвращает все активные проекты, отсортированные по названию в алфавитном порядке.
     */
    List<Project> findByActiveTrueOrderByNameAsc();

    /**
     * Ищет проект по точному названию без учёта регистра.
     */
    Optional<Project> findByNameIgnoreCase(String name);
}
