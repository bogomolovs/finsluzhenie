package ru.finsluzhenie.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import ru.finsluzhenie.model.ClosedPeriod;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

/**
 * Репозиторий для работы с закрытыми расчётными периодами ({@link ClosedPeriod}).
 */
public interface ClosedPeriodRepository extends JpaRepository<ClosedPeriod, Long> {

    /**
     * Возвращает все закрытые периоды, отсортированные от самых свежих к более ранним.
     */
    List<ClosedPeriod> findAllByOrderByStartDateDescEndDateDesc();

    /**
     * Проверяет, попадает ли указанная дата хотя бы в один закрытый интервал (включительно).
     */
    @Query("SELECT COUNT(c) > 0 FROM ClosedPeriod c WHERE c.startDate <= :date AND c.endDate >= :date")
    boolean isDateInClosedPeriod(@Param("date") LocalDate date);

    /**
     * Находит первый закрытый период, в который попадает указанная дата (для формирования информативного сообщения об ошибке).
     */
    @Query("SELECT c FROM ClosedPeriod c WHERE c.startDate <= :date AND c.endDate >= :date ORDER BY c.startDate ASC")
    List<ClosedPeriod> findMatchingPeriods(@Param("date") LocalDate date);

    /**
     * Проверяет наличие пересекающихся интервалов при добавлении нового закрытого периода.
     */
    @Query("SELECT COUNT(c) > 0 FROM ClosedPeriod c WHERE c.startDate <= :endDate AND c.endDate >= :startDate")
    boolean existsOverlappingPeriod(@Param("startDate") LocalDate startDate, @Param("endDate") LocalDate endDate);

    default Optional<ClosedPeriod> findFirstMatchingPeriod(LocalDate date) {
        List<ClosedPeriod> list = findMatchingPeriods(date);
        return list.isEmpty() ? Optional.empty() : Optional.of(list.get(0));
    }
}
