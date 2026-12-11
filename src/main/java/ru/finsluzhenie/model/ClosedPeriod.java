package ru.finsluzhenie.model;

import jakarta.persistence.*;
import java.time.LocalDate;

/**
 * Сущность закрытого расчётного периода (интервала дат «с — по» включительно).
 * <p>
 * Операции, дата которых попадает хотя бы в один сохранённый интервал,
 * защищены от добавления, редактирования и удаления.
 */
@Entity
@Table(name = "closed_periods")
public class ClosedPeriod {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    // Дата начала закрытого периода (включительно)
    @Column(name = "start_date", nullable = false)
    private LocalDate startDate;

    // Дата окончания закрытого периода (включительно)
    @Column(name = "end_date", nullable = false)
    private LocalDate endDate;

    // Необязательное примечание (например, «I квартал 2026» или «Январь 2026»)
    @Column(name = "comment", length = 255)
    private String comment;

    public ClosedPeriod() {}

    public ClosedPeriod(LocalDate startDate, LocalDate endDate, String comment) {
        this.startDate = startDate;
        this.endDate = endDate;
        this.comment = comment;
    }

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public LocalDate getStartDate() { return startDate; }
    public void setStartDate(LocalDate startDate) { this.startDate = startDate; }

    public LocalDate getEndDate() { return endDate; }
    public void setEndDate(LocalDate endDate) { this.endDate = endDate; }

    public String getComment() { return comment; }
    public void setComment(String comment) { this.comment = comment; }
}
