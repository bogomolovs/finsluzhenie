package ru.finsluzhenie.config;

import com.p6spy.engine.spy.appender.MessageFormattingStrategy;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class CleanSqlLogFormat implements MessageFormattingStrategy {

    // Находим пару "имя_таблицы алиас_вида_ec1_0"
    private static final Pattern ALIAS_DEF_PATTERN =
            Pattern.compile("([a-zA-Z0-9_]+)\\s+([a-zA-Z]+[0-9]+_[0-9]+)");

    @Override
    public String formatMessage(int connectionId, String now, long elapsed, String category,
                                String prepared, String sql, String url) {
        if (sql == null || sql.isBlank()) {
            return "";
        }

        String cleanSql = sql.trim();

        // Если в запросе нет JOIN с несколькими таблицами — убираем псевдонимы Hibernate
        if (!cleanSql.toLowerCase().contains(" join ")) {
            Matcher matcher = ALIAS_DEF_PATTERN.matcher(cleanSql);
            while (matcher.find()) {
                String tableName = matcher.group(1);
                String alias = matcher.group(2);
                cleanSql = cleanSql.replace(tableName + " " + alias, tableName);
                cleanSql = cleanSql.replace(alias + ".", "");
            }
        }

        // Убираем случайную точку сразу после SELECT (если была склейка)
        cleanSql = cleanSql.replaceAll("(?i)\\bselect\\.", "SELECT ");

        cleanSql = cleanSql
                .replaceAll("(?i)\\bselect\\b", "SELECT")
                .replaceAll("(?i)\\bfrom\\b", "\nFROM")
                .replaceAll("(?i)\\bwhere\\b", "\nWHERE")
                .replaceAll("(?i)\\band\\b", "\n  AND")
                .replaceAll("(?i)\\border by\\b", "\nORDER BY")
                .replaceAll("(?i)\\bgroup by\\b", "\nGROUP BY")
                .replaceAll(" {2,}", " ");

        return "SQL (" + elapsed + "ms):\n" + cleanSql + ";";
    }
}
