package ru.finsluzhenie.model;

/**
 * Перечисление доступных счетов / способов движения денежных средств.
 * Используется для раздельного учёта остатков и оборотов по кассе и расчётному счёту.
 */
public enum PaymentMethod {
    CASH("Наличные"),
    NON_CASH("Безналичные");

    // Человекочитаемое название счёта для отображения в интерфейсе и отчётах
    private final String title;

    PaymentMethod(String title) {
        this.title = title;
    }

    public String getTitle() {
        return title;
    }
}
