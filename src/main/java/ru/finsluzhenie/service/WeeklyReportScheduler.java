package ru.finsluzhenie.service;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import ru.finsluzhenie.config.ServiceTools;

import java.math.BigDecimal;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.Map;

/**
 * Планировщик автоматической еженедельной отправки сводки о состоянии средств
 * в закрытый Telegram-канал.
 */
@Service
public class WeeklyReportScheduler {

    private final JdbcTemplate jdbcTemplate;
    private final TelegramNotificationService telegramService;
    private final ServiceTools serviceTools;

    public WeeklyReportScheduler(JdbcTemplate jdbcTemplate,
                                 TelegramNotificationService telegramService,
                                 ServiceTools serviceTools) {
        this.jdbcTemplate = jdbcTemplate;
        this.telegramService = telegramService;
        this.serviceTools = serviceTools;
    }

    /**
     * Запускается каждое воскресенье в 07:00 по времени сервера (Europe/Moscow).
     * Формат cron: секунда минута час день_месяца месяц день_недели
     */
    @Scheduled(cron = "0 0 7 * * SUN", zone = "Europe/Moscow")
    public void sendWeeklyBalanceReport() {
        try {
            LocalDate today = LocalDate.now();
            LocalDate weekStart = today.minusDays(6);
            DateTimeFormatter df = DateTimeFormatter.ofPattern("dd.MM.yyyy");

            // 1. Текущие остатки по счетам (наличные и безналичные)
            Map<String, Object> balances = jdbcTemplate.queryForMap("""
                    SELECT
                        COALESCE(SUM(CASE WHEN payment_method = 'CASH' AND income = 1 THEN amount
                                          WHEN payment_method = 'CASH' AND income = 0 THEN -amount ELSE 0 END), 0) AS cash_bal,
                        COALESCE(SUM(CASE WHEN payment_method = 'NON_CASH' AND income = 1 THEN amount
                                          WHEN payment_method = 'NON_CASH' AND income = 0 THEN -amount ELSE 0 END), 0) AS non_cash_bal
                    FROM transactions
                    WHERE parent_id IS NULL
                    """);

            BigDecimal cashBal = toBigDecimal(balances.get("cash_bal"));
            BigDecimal nonCashBal = toBigDecimal(balances.get("non_cash_bal"));
            BigDecimal totalBal = cashBal.add(nonCashBal);

            // 2. Остаток нераспределённых средств в подотчёте (открытые выдачи минус чеки по ним)
            BigDecimal advanceLeft = jdbcTemplate.queryForObject("""
                    SELECT COALESCE(SUM(
                        t.amount - COALESCE((SELECT SUM(c.amount) FROM transactions c WHERE c.parent_id = t.id), 0)
                    ), 0)
                    FROM transactions t
                    LEFT JOIN expense_categories ec ON t.category_id = ec.id
                    WHERE t.income = 0
                      AND t.parent_id IS NULL
                      AND TRIM(COALESCE(ec.name, '')) IN ('Подотчет', 'подотчет')
                    """, BigDecimal.class);
            if (advanceLeft == null) advanceLeft = BigDecimal.ZERO;

            // 3. Обороты за последние 7 дней (без начальных остатков и закрытых подотчётов)
            String startStr = weekStart.toString();
            String endStr = today.toString();

            Map<String, Object> weekFlow = jdbcTemplate.queryForMap("""
                    SELECT
                        COALESCE(SUM(CASE WHEN t.income = 1 THEN t.amount ELSE 0 END), 0) AS week_in,
                        COALESCE(SUM(CASE WHEN t.income = 0
                                           AND NOT (t.parent_id IS NULL AND TRIM(COALESCE(ec.name, '')) IN ('Подотчет', 'подотчет'))
                                          THEN t.amount ELSE 0 END), 0) AS week_out
                    FROM transactions t
                    LEFT JOIN expense_categories ec ON t.category_id = ec.id
                    WHERE COALESCE(t.opening_balance, 0) = 0
                      AND date(CASE WHEN typeof(t.date) = 'integer' THEN datetime(t.date / 1000, 'unixepoch', 'localtime') ELSE t.date END)
                          BETWEEN date(?) AND date(?)
                    """, startStr, endStr);

            BigDecimal weekIn = toBigDecimal(weekFlow.get("week_in"));
            BigDecimal weekOut = toBigDecimal(weekFlow.get("week_out"));

            // Формируем обезличенное сообщение для закрытого канала
            String text = """
                    📊 <b>Еженедельный отчёт о состоянии средств</b>
                    <i>Период: %s — %s</i>

                    💼 <b>Остатки на сегодня:</b>
                    • Наличные (Касса): <code>%s ₽</code>
                    • Безналичные (Счёт): <code>%s ₽</code>
                    • <b>Общий остаток:</b> <code>%s ₽</code>
                    • В подотчёте на руках: <code>%s ₽</code>

                    📈 <b>Движение за неделю:</b>
                    • Поступило: <code>+%s ₽</code>
                    • Израсходовано: <code>-%s ₽</code>
                    """.formatted(
                    weekStart.format(df), today.format(df),
                    fmt(cashBal), fmt(nonCashBal), fmt(totalBal), fmt(advanceLeft),
                    fmt(weekIn), fmt(weekOut)
            );

            telegramService.sendMessage(text);
            serviceTools.log("Еженедельный отчёт успешно отправлен в Telegram.");

        } catch (Exception ex) {
            serviceTools.log("Ошибка формирования еженедельного отчёта для Telegram: " + ex.getMessage());
        }
    }

    private BigDecimal toBigDecimal(Object val) {
        if (val == null) return BigDecimal.ZERO;
        if (val instanceof BigDecimal bd) return bd;
        return new BigDecimal(val.toString());
    }

    private String fmt(BigDecimal val) {
        DecimalFormatSymbols symbols = new DecimalFormatSymbols(Locale.forLanguageTag("ru-RU"));
        symbols.setGroupingSeparator(' ');
        symbols.setDecimalSeparator('.');
        DecimalFormat df = new DecimalFormat("#,##0.00", symbols);
        return df.format(val);
    }
}
