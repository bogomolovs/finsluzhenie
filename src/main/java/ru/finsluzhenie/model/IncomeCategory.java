package ru.finsluzhenie.model;

import jakarta.persistence.*;

/**
 * Сущность «Категория приходов» (Тип поступлений).
 * Хранится в таблице income_categories и позволяет классифицировать источники
 * поступления средств (например: «Сумма за день», «Добровольные пожертвования»).
 */
@Entity
@Table(name = "income_categories")
public class IncomeCategory {

    // Уникальный идентификатор категории прихода
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    // Уникальное наименование типа прихода
    @Column(nullable = false, unique = true)
    private String name;

    // Флаг активности записи в справочнике
    @Column(nullable = false)
    private boolean active = true;

    public IncomeCategory() {}

    public IncomeCategory(String name) {
        this.name = name;
    }

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public boolean isActive() { return active; }
    public void setActive(boolean active) { this.active = active; }
}
