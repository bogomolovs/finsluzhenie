package ru.finsluzhenie.model;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.persistence.*;

/**
 * Справочник категорий (1-й уровень) и подкатегорий (2-й уровень) расходов.
 * Если {@code parent == null}, запись является родительской категорией.
 * Если {@code parent != null}, запись является подкатегорией, привязанной к родительской категории.
 */
@Entity
@Table(name = "expense_categories", uniqueConstraints = {
        @UniqueConstraint(columnNames = {"parent_id", "name"})
})
public class ExpenseCategory {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "name", nullable = false, length = 150)
    private String name;

    @ManyToOne(fetch = FetchType.EAGER)
    @JoinColumn(name = "parent_id")
    private ExpenseCategory parent;

    @Column(name = "active", nullable = false)
    private boolean active = true;

    public ExpenseCategory() {}

    public ExpenseCategory(String name) {
        this.name = name;
        this.active = true;
    }

    public ExpenseCategory(String name, ExpenseCategory parent) {
        this.name = name;
        this.parent = parent;
        this.active = true;
    }

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public String getName() { return name; }
    public void setName(String name) { this.name = name; }

    public ExpenseCategory getParent() { return parent; }
    public void setParent(ExpenseCategory parent) { this.parent = parent; }

    public boolean isActive() { return active; }
    public void setActive(boolean active) { this.active = active; }

    /**
     * Возвращает {@code true}, если это категория 1-го уровня (без родителя).
     */
    @Transient
    public boolean isRootCategory() {
        return this.parent == null;
    }

    /**
     * Возвращает ID родительской категории (или {@code null} для категории 1-го уровня) для JSON API.
     */
    @Transient
    public Long getParentId() {
        return (this.parent != null) ? this.parent.getId() : null;
    }

    /**
     * Возвращает полное отображаемое название: «Категория → Подкатегория» или просто «Категория».
     */
    @Transient
    @JsonIgnore
    public String getFullTitle() {
        if (this.parent != null) {
            return this.parent.getName() + " → " + this.name;
        }
        return this.name;
    }
}
