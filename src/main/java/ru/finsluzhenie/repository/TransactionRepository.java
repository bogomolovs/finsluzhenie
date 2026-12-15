package ru.finsluzhenie.repository;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import ru.finsluzhenie.model.ExpenseCategory;
import ru.finsluzhenie.model.PaymentMethod;
import ru.finsluzhenie.model.Transaction;

import java.time.LocalDate;
import java.util.List;
import java.util.Set;

/**
 * Главный репозиторий финансовых операций (таблица transactions).
 */
public interface TransactionRepository extends JpaRepository<Transaction, Long> {

    // Все операции в хронологическом порядке убывания (от свежих к старым)
    List<Transaction> findAllByOrderByDateDescIdDesc();

    // Все операции за указанный период (включая вложенные чеки) для формирования аналитических отчётов
    List<Transaction> findByDateBetweenOrderByDateAscIdAsc(LocalDate startDate, LocalDate endDate);

    // Проверяет, используется ли категория расходов хотя бы в одной операции (для защиты от удаления)
    boolean existsByExpenseCategoryId(Long categoryId);

    // Проверяет, используется ли тип прихода хотя бы в одной операции (для защиты от удаления)
    boolean existsByIncomeCategoryId(Long incomeCategoryId);

    // Постраничная выборка операций начиная с указанной даты
    Page<Transaction> findByDateGreaterThanEqual(LocalDate fromDate, Pageable pageable);

    // Только основные операции верхнего уровня (без вложенных чеков подотчёта)
    List<Transaction> findByParentTransactionIsNullOrderByDateDescIdDesc();

    // Постраничный вывод основного журнала без фильтра по датам
    Page<Transaction> findByParentTransactionIsNull(Pageable pageable);

    // Постраничный вывод основного журнала начиная с даты fromDate
    Page<Transaction> findByParentTransactionIsNullAndDateGreaterThanEqual(LocalDate fromDate, Pageable pageable);

    // Постраничный вывод основного журнала по дату toDate включительно
    Page<Transaction> findByParentTransactionIsNullAndDateLessThanEqual(LocalDate toDate, Pageable pageable);

    // Постраничный вывод основного журнала за закрытый диапазон дат [fromDate; toDate]
    Page<Transaction> findByParentTransactionIsNullAndDateBetween(LocalDate fromDate, LocalDate toDate, Pageable pageable);

    // Все вложенные чеки / позиции расходов по конкретному родительскому подотчёту
    List<Transaction> findByParentTransactionIdOrderByDateAscIdAsc(Long parentId);

    /**
     * Агрегированный расчёт балансов (Наличные и Безналичные) прямо на уровне БД за период [startDate; endDate].
     * Возвращает массив из двух элементов: [0] = cashBalance, [1] = nonCashBalance.
     */
    @Query("""
            SELECT
                COALESCE(SUM(CASE WHEN t.paymentMethod = :cash THEN (CASE WHEN t.income = true THEN t.amount ELSE -t.amount END) ELSE 0 END), 0),
                COALESCE(SUM(CASE WHEN t.paymentMethod = :nonCash THEN (CASE WHEN t.income = true THEN t.amount ELSE -t.amount END) ELSE 0 END), 0)
            FROM Transaction t
            WHERE t.parentTransaction IS NULL
              AND t.date BETWEEN :startDate AND :endDate
            """)
    List<Object[]> calculateBalancesBetween(@Param("startDate") LocalDate startDate,
                                            @Param("endDate") LocalDate endDate,
                                            @Param("cash") PaymentMethod cash,
                                            @Param("nonCash") PaymentMethod nonCash);

    /**
     * Суммы потраченных средств в разрезе каждого родительского подотчёта (для определения закрытых подотчётов).
     */
    @Query("""
            SELECT t.parentTransaction.id, COALESCE(SUM(t.amount), 0)
            FROM Transaction t
            WHERE t.parentTransaction IS NOT NULL
            GROUP BY t.parentTransaction.id
            """)
    List<Object[]> sumSpentByAdvance();

    // Список родительских подотчётов, у которых есть хотя бы один вложенный чек
    @Query("SELECT DISTINCT t.parentTransaction.id FROM Transaction t WHERE t.parentTransaction IS NOT NULL")
    Set<Long> findAdvanceIdsWithChildren();

    // Множество ID всех используемых категорий расходов
    @Query("SELECT DISTINCT t.expenseCategory.id FROM Transaction t WHERE t.expenseCategory IS NOT NULL")
    Set<Long> findAllUsedExpenseCategoryIds();

    // Множество ID всех используемых категорий приходов
    @Query("SELECT DISTINCT t.incomeCategory.id FROM Transaction t WHERE t.incomeCategory IS NOT NULL")
    Set<Long> findAllUsedIncomeCategoryIds();

    @Query("SELECT DISTINCT t.project.id FROM Transaction t WHERE t.project IS NOT NULL")
    Set<Long> findUsedProjectIds();

    @Query("SELECT COUNT(t) FROM Transaction t WHERE t.expenseCategory.id = :categoryId AND t.date < :startOfCurrentYear")
    long countByCategoryBeforeDate(@Param("categoryId") Long categoryId, @Param("startOfCurrentYear") LocalDate startOfCurrentYear);

    @Modifying
    @Query("UPDATE Transaction t SET t.expenseCategory = :newCategory WHERE t.expenseCategory.id = :oldCategoryId AND t.date >= :startOfCurrentYear")
    int reassignCategoryFromDate(@Param("oldCategoryId") Long oldCategoryId,
                                 @Param("newCategory") ExpenseCategory newCategory,
                                 @Param("startOfCurrentYear") LocalDate startOfCurrentYear);


}
