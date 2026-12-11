package ru.finsluzhenie.model;

import jakarta.persistence.*;

/**
 * Сущность «Категория расходов» (Тип трат).
 * Хранится в таблице expense_categories и используется для классификации
 * расходных операций и группировки затрат в управленческих отчётах.
 */
@Entity
@Table(name = "expense_categories")
public class ExpenseCategory {

    // Уникальный идентификатор категории (автоинкремент)
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    // Наименование статьи расхода (уникальное в пределах справочника)
    @Column(nullable = false, unique = true)
    private String name;

    // Флаг активности: при архивации категории старые операции и отчёты сохраняют целостность
    @Column(nullable = false)
    private boolean active = true;

    public ExpenseCategory() {}

    public ExpenseCategory(String name) {
        this.name = name;
    }

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public boolean isActive() { return active; }
    public void setActive(boolean active) { this.active = active; }
}
