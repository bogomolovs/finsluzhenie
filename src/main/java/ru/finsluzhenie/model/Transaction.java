package ru.finsluzhenie.model;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * Центральная сущность предметной области — «Финансовая операция».
 * Хранится в таблице transactions и объединяет все виды движений средств:
 * - приходы и расходы (по наличному и безналичному счёту);
 * - начальные входящие остатки на 1-е число месяца (флаг openingBalance);
 * - выдачу средств в подотчёт и детализацию чеков по ним (иерархия parentTransaction).
 */
@Entity
@Table(name = "transactions")
public class Transaction {

    // Уникальный идентификатор операции
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    // Направление операции: true = Приход средств, false = Расход средств
    @Column(nullable = false)
    private boolean income;

    // Счёт списания или зачисления: Наличные (CASH) или Безналичные (NON_CASH)
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private PaymentMethod paymentMethod;

    // Сумма операции с фиксированной точностью до 2 знаков после запятой
    @Column(nullable = false, precision = 15, scale = 2)
    private BigDecimal amount;

    // Дата совершения операции (для начальных остатков всегда фиксируется 1-е число месяца)
    @Column(nullable = false)
    private LocalDate date;

    // Ссылка на категорию трат (заполняется только для расходных операций)
    @ManyToOne
    @JoinColumn(name = "category_id")
    private ExpenseCategory expenseCategory;

    // Ссылка на тип прихода (заполняется для приходных операций)
    @ManyToOne(fetch = FetchType.EAGER)
    @JoinColumn(name = "income_category_id")
    private IncomeCategory incomeCategory;

    // Текстовое описание / примечание (назначение платежа, номер чека, ответственный)
    @Column(length = 1000)
    private String comment;

    // Признак начального остатка: true = входящее сальдо на 1-е число (не входит в обороты за период)
    @Column(nullable = false)
    private boolean openingBalance = false;

    // Ссылка на родительскую операцию «Подотчёт» (заполняется только для вложенных чеков подотчёта)
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "parent_id")
    private Transaction parentTransaction;

    // Аналитическое субконто — привязка расхода к конкретному проекту (может быть null)
    @ManyToOne(fetch = FetchType.EAGER)
    @JoinColumn(name = "project_id")
    private Project project;

    @Transient
    public String getExpenseCategoryDisplayName() {
        if (this.expenseCategory == null) {
            return "—";
        }
        return this.expenseCategory.getFullTitle();
    }
    public Transaction() {}

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public boolean isIncome() { return income; }
    public void setIncome(boolean income) { this.income = income; }
    public PaymentMethod getPaymentMethod() { return paymentMethod; }
    public void setPaymentMethod(PaymentMethod paymentMethod) { this.paymentMethod = paymentMethod; }
    public BigDecimal getAmount() { return amount; }
    public void setAmount(BigDecimal amount) { this.amount = amount; }
    public LocalDate getDate() { return date; }
    public void setDate(LocalDate date) { this.date = date; }
    public ExpenseCategory getExpenseCategory() { return expenseCategory; }
    public void setExpenseCategory(ExpenseCategory expenseCategory) { this.expenseCategory = expenseCategory; }
    public IncomeCategory getIncomeCategory() { return incomeCategory; }
    public void setIncomeCategory(IncomeCategory incomeCategory) { this.incomeCategory = incomeCategory; }
    public String getComment() { return comment; }
    public void setComment(String comment) { this.comment = comment; }
    public boolean isOpeningBalance() { return openingBalance; }
    public void setOpeningBalance(boolean openingBalance) { this.openingBalance = openingBalance; }
    public Transaction getParentTransaction() { return parentTransaction; }
    public void setParentTransaction(Transaction parentTransaction) { this.parentTransaction = parentTransaction; }
    public Project getProject() { return project; }
    public void setProject(Project project) { this.project = project; }

    /** Возвращает полное отображаемое название категории прихода для журнала: «Категория → Подкатегория» или просто «Категория». */
    @Transient
    public String getIncomeCategoryDisplayName() {
        return (this.incomeCategory != null) ? this.incomeCategory.getFullTitle() : "—";
    }


}
