package ru.finsluzhenie.model;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.persistence.*;

/**
 * Справочник категорий (1-й уровень) и подкатегорий (2-й уровень) приходов.
 * Если {@code parent == null}, запись является родительской категорией.
 * Если {@code parent != null}, запись является подкатегорией, привязанной к родительской категории.
 */
@Entity
@Table(name = "income_categories", uniqueConstraints = {
        @UniqueConstraint(columnNames = {"parent_id", "name"})
})
public class IncomeCategory {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "name", nullable = false, length = 150)
    private String name;

    @ManyToOne(fetch = FetchType.EAGER)
    @JoinColumn(name = "parent_id")
    private IncomeCategory parent;

    @Column(name = "active", nullable = false)
    private boolean active = true;

    public IncomeCategory() {}

    public IncomeCategory(String name) {
        this.name = name;
        this.active = true;
    }

    public IncomeCategory(String name, IncomeCategory parent) {
        this.name = name;
        this.parent = parent;
        this.active = true;
    }

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public String getName() { return name; }
    public void setName(String name) { this.name = name; }

    public IncomeCategory getParent() { return parent; }
    public void setParent(IncomeCategory parent) { this.parent = parent; }

    public boolean isActive() { return active; }
    public void setActive(boolean active) { this.active = active; }

    /** Возвращает {@code true}, если это категория прихода 1-го уровня (без родителя). */
    @Transient
    public boolean isRootCategory() {
        return this.parent == null;
    }

    /** Возвращает ID родительской категории (или {@code null} для 1-го уровня) для JSON API. */
    @Transient
    public Long getParentId() {
        return (this.parent != null) ? this.parent.getId() : null;
    }

    /** Возвращает полное отображаемое название: «Категория → Подкатегория» или просто «Категория». */
    @Transient
    @JsonIgnore
    public String getFullTitle() {
        if (this.parent != null) {
            return this.parent.getName() + " → " + this.name;
        }
        return this.name;
    }
}
