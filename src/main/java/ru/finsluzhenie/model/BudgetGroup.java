package ru.finsluzhenie.model;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * Контрольная бюджетная проекция (#Д) на календарный год (#Б).
 * Привязка к (year) позволяет сохранять историю изменений состава категорий (#А) и годовых лимитов (#Г).
 */
@Entity
@Table(name = "budget_groups", uniqueConstraints = {
        @UniqueConstraint(columnNames = {"budget_year", "name"})
})
public class BudgetGroup {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "budget_year", nullable = false)
    private int year;

    @Column(name = "name", nullable = false, length = 150)
    private String name;

    @Column(name = "limit_amount", nullable = false, precision = 15, scale = 2)
    private BigDecimal limitAmount;

    @ManyToMany(fetch = FetchType.EAGER)
    @JoinTable(
            name = "budget_group_categories",
            joinColumns = @JoinColumn(name = "budget_group_id"),
            inverseJoinColumns = @JoinColumn(name = "expense_category_id")
    )
    @OrderBy("name ASC")
    private Set<ExpenseCategory> categories = new LinkedHashSet<>();

    public BudgetGroup() {}

    public BudgetGroup(int year, String name, BigDecimal limitAmount, Set<ExpenseCategory> categories) {
        this.year = year;
        this.name = name;
        this.limitAmount = limitAmount;
        if (categories != null) {
            this.categories = new LinkedHashSet<>(categories);
        }
    }

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public int getYear() { return year; }
    public void setYear(int year) { this.year = year; }

    public String getName() { return name; }
    public void setName(String name) { this.name = name; }

    public BigDecimal getLimitAmount() { return limitAmount; }
    public void setLimitAmount(BigDecimal limitAmount) { this.limitAmount = limitAmount; }

    public Set<ExpenseCategory> getCategories() { return categories; }
    public void setCategories(Set<ExpenseCategory> categories) { this.categories = categories; }
}
