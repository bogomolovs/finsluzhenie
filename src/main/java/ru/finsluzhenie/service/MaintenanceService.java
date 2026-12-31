package ru.finsluzhenie.service;

import net.lingala.zip4j.ZipFile;
import net.lingala.zip4j.model.ZipParameters;
import net.lingala.zip4j.model.enums.AesKeyStrength;
import net.lingala.zip4j.model.enums.EncryptionMethod;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.InputStreamResource;
import org.springframework.core.io.support.EncodedResource;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.finsluzhenie.config.ServiceTools;
import ru.finsluzhenie.model.PaymentMethod;
import ru.finsluzhenie.model.Transaction;
import ru.finsluzhenie.repository.TransactionRepository;

import javax.sql.DataSource;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.stream.Stream;

/**
 * Сервис системного обслуживания и администрирования БД.
 * Отвечает за:
 * - создание зашифрованных AES-256 ZIP-архивов базы данных со сбросом WAL-журнала;
 * - потабличное восстановление данных из резервных копий с сохранением целостности схемы;
 * - транзакционное выполнение пакетных .sql-скриптов импорта;
 * - установку начальных входящих остатков на 1-е число выбранного месяца;
 * - управление настройками и выгрузкой лог-файла finsluzhenie.log.
 */
@Service
public class MaintenanceService {

    // Контейнер для возврата имени и байтов сформированного ZIP-архива
    public record BackupArchive(String filename, byte[] bytes) {}

    // Ключ шифрования БД и ZIP-архивов из переменных окружения
    @Value("${app.db.encryption-key}")
    private String encryptionKey;

    // Актуальная версия ПО из pom.xml (например, 2.5.0)
    @Value("${app.version:unknown}")
    private String appVersion;

    private final DataSource dataSource;
    private final ServiceTools serviceTools;
    private final TransactionRepository transactionRepo;

    public MaintenanceService(DataSource dataSource,
                              ServiceTools serviceTools,
                              TransactionRepository transactionRepo) {
        this.dataSource = dataSource;
        this.serviceTools = serviceTools;
        this.transactionRepo = transactionRepo;
    }

    /**
     * Сбрасывает несохранённые транзакции из WAL-буфера SQLite в основной файл .db
     * и упаковывает его в защищённый паролем ZIP-архив (AES-256).
     */
    public BackupArchive createEncryptedBackup() throws IOException {
        Path dbPath = Path.of("finsluzhenie.db");
        if (!Files.exists(dbPath)) {
            throw new IllegalStateException("Файл базы данных не найден");
        }

        String dbVersion = "0";
        // Принудительный сброс WAL-журнала и чтение версии схемы БД из system_settings
        try (Connection conn = dataSource.getConnection();
             Statement stmt = conn.createStatement()) {
            stmt.execute("PRAGMA wal_checkpoint(TRUNCATE);");
            try (ResultSet rs = stmt.executeQuery("SELECT * FROM system_settings")) {
                while (rs.next()) {
                    String k = rs.getString(1);
                    String v = rs.getString(2);
                    if (k != null && v != null && k.toLowerCase().contains("version") && !v.isBlank()) {
                        dbVersion = v.trim().replaceFirst("^[vV]", "");
                        break;
                    }
                }
            }
        } catch (Exception ignored) {}

        String rawAppVer = (appVersion != null && !appVersion.isBlank()) ? appVersion.trim() : "unknown";
        String appVerTag = rawAppVer.startsWith("v") || rawAppVer.startsWith("V") ? rawAppVer : "v" + rawAppVer;

        String ts = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm"));
        String zipName = "finsluzhenie_backup_" + appVerTag + "_db" + dbVersion + "_" + ts + ".zip";

        Path tempZip = Files.createTempFile("backup_", ".zip");

        try {
            ZipParameters params = new ZipParameters();
            params.setEncryptFiles(true);
            params.setEncryptionMethod(EncryptionMethod.AES);
            params.setAesKeyStrength(AesKeyStrength.KEY_STRENGTH_256);

            try (ZipFile zipFile = new ZipFile(tempZip.toFile(), encryptionKey.toCharArray())) {
                zipFile.addFile(dbPath.toFile(), params);
            }

            byte[] content = Files.readAllBytes(tempZip);
            serviceTools.log("Скачан зашифрованный ZIP-бэкап базы данных: " + zipName);
            return new BackupArchive(zipName, content);
        } finally {
            Files.deleteIfExists(tempZip);
        }
    }

    /**
     * Переключает активность записи событий в лог-файл.
     */
    public void setLoggingEnabled(boolean enabled) {
        serviceTools.setLoggingEnabled(enabled);
    }

    /**
     * Считывает весь файл finsluzhenie.log в массив байт для скачивания.
     */
    public byte[] readLogFile() throws IOException {
        Path logPath = Path.of("finsluzhenie.log");
        if (!Files.exists(logPath)) {
            throw new IllegalStateException("Лог-файл пока не создан");
        }
        return Files.readAllBytes(logPath);
    }

    /**
     * Возвращает последние N строк лога для быстрого просмотра в окне «Сервис».
     */
    public List<String> getRecentLogs(int limit) {
        Path logPath = Path.of("finsluzhenie.log");
        if (!Files.exists(logPath)) {
            return List.of("Лог-файл пока не создан.");
        }
        try {
            List<String> allLines = Files.readAllLines(logPath, StandardCharsets.UTF_8);
            int fromIndex = Math.max(0, allLines.size() - limit);
            return allLines.subList(fromIndex, allLines.size());
        } catch (IOException e) {
            return List.of("Ошибка при чтении лога: " + e.getMessage());
        }
    }
    /**
     * Устанавливает начальные остатки (Нал / Безнал) строго на 1-е число выбранного месяца,
     * предварительно удаляя предыдущие записи начальных остатков.
     */
    @Transactional
    public String setOpeningBalance(BigDecimal cashAmount, BigDecimal nonCashAmount, int monthNum, int yearNum) {
        YearMonth targetMonth = YearMonth.of(yearNum, monthNum);
        if (targetMonth.isAfter(YearMonth.now())) {
            throw new IllegalArgumentException("Нельзя указывать будущий месяц для начальных остатков!");
        }

        // Жёсткая привязка к 1-му числу выбранного месяца
        LocalDate opDate = targetMonth.atDay(1);
        String periodLabel = opDate.format(DateTimeFormatter.ofPattern("dd.MM.yyyy"));

        transactionRepo.findAll().stream()
                .filter(Transaction::isOpeningBalance)
                .forEach(transactionRepo::delete);

        if (cashAmount != null && cashAmount.compareTo(BigDecimal.ZERO) > 0) {
            Transaction t = new Transaction();
            t.setIncome(true);
            t.setOpeningBalance(true);
            t.setPaymentMethod(PaymentMethod.CASH);
            t.setAmount(cashAmount);
            t.setDate(opDate);
            t.setComment("Начальный остаток (Наличные) на " + periodLabel);
            transactionRepo.save(t);
        }
        if (nonCashAmount != null && nonCashAmount.compareTo(BigDecimal.ZERO) > 0) {
            Transaction t = new Transaction();
            t.setIncome(true);
            t.setOpeningBalance(true);
            t.setPaymentMethod(PaymentMethod.NON_CASH);
            t.setAmount(nonCashAmount);
            t.setDate(opDate);
            t.setComment("Начальный остаток (Безналичные) на " + periodLabel);
            transactionRepo.save(t);
        }
        serviceTools.log("Установлены начальные остатки на " + periodLabel + ": Нал=" + cashAmount + ", Безнал=" + nonCashAmount);
        return periodLabel;
    }

    /**
     * Распаковывает загруженный зашифрованный ZIP-архив, подключает его через ATTACH DATABASE
     * и потаблично переносит данные в текущую БД внутри транзакции (с поддержкой старых версий архивов).
     */
    public void restoreFromBackup(InputStream zipInputStream, String originalFilename) throws Exception {
        Path tempDir = null;
        try {
            tempDir = Files.createTempDirectory("finsluzhenie_restore_");
            Path uploadedZip = tempDir.resolve("upload.zip");
            Files.copy(zipInputStream, uploadedZip);

            try (ZipFile zipFile = new ZipFile(uploadedZip.toFile(), encryptionKey.toCharArray())) {
                zipFile.extractAll(tempDir.toString());
            }

            Path extractedDb = tempDir.resolve("finsluzhenie.db");
            if (!Files.exists(extractedDb)) {
                throw new IllegalArgumentException("Внутри архива не найден файл finsluzhenie.db.");
            }

            String safePath = extractedDb.toAbsolutePath().toString().replace("\\", "/").replace("'", "''");
            String safeKey = encryptionKey.replace("'", "''");

            try (Connection conn = dataSource.getConnection();
                 Statement st = conn.createStatement()) {
                st.execute("ATTACH DATABASE '" + safePath + "' AS bkp KEY '" + safeKey + "';");
                try {
                    // Получаем список всех пользовательских таблиц в текущей схеме БД
                    List<String> currentTables = new ArrayList<>();
                    try (ResultSet rs = st.executeQuery(
                            "SELECT name FROM main.sqlite_master WHERE type='table' AND name NOT LIKE 'sqlite_%';")) {
                        while (rs.next()) {
                            currentTables.add(rs.getString(1));
                        }
                    }

                    // Получаем список таблиц, присутствующих в архиве резервной копии
                    Set<String> backupTables = new HashSet<>();
                    try (ResultSet rs = st.executeQuery(
                            "SELECT name FROM bkp.sqlite_master WHERE type='table' AND name NOT LIKE 'sqlite_%';")) {
                        while (rs.next()) {
                            backupTables.add(rs.getString(1));
                        }
                    }
                    // Временно отключаем проверку внешних ключей на момент перезаливки таблиц
                    st.execute("PRAGMA foreign_keys = OFF;");
                    st.execute("BEGIN TRANSACTION;");
                    try {
                        for (String table : currentTables) {
                            if (backupTables.contains(table)) {
                                st.execute("DELETE FROM main.\"" + table + "\";");
                                st.execute("INSERT INTO main.\"" + table + "\" SELECT * FROM bkp.\"" + table + "\";");
                            } else if (!"system_settings".equalsIgnoreCase(table)) {
                                // Очищаем новые таблицы, которых ещё не было в старом бэкапе
                                st.execute("DELETE FROM main.\"" + table + "\";");
                            }
                        }
                        st.execute("COMMIT;");
                    } catch (Exception ex) {
                        st.execute("ROLLBACK;");
                        throw ex;
                    } finally {
                        st.execute("PRAGMA foreign_keys = ON;");
                    }
                } finally {
                    st.execute("DETACH DATABASE bkp;");
                }
            }

            serviceTools.log("База данных успешно восстановлена из резервной копии: " + originalFilename);
        } catch (Exception e) {
            serviceTools.log("Ошибка восстановления из бэкапа: " + e.getMessage());
            throw e;
        } finally {
            // Гарантированно удаляем временные распакованные файлы с диска
            if (tempDir != null) {
                try (Stream<Path> walk = Files.walk(tempDir)) {
                    walk.sorted(Comparator.reverseOrder()).forEach(p -> {
                        try { Files.deleteIfExists(p); } catch (IOException ignored) {}
                    });
                } catch (IOException ignored) {}
            }
        }
    }

    /**
     * Выполняет пакетный .sql-скрипт внутри единой транзакции.
     * При любой синтаксической или логической ошибке выполняет полный откат (ROLLBACK).
     */
    public void executeSqlScript(InputStream sqlInputStream, String fileName) throws Exception {
        try (Connection conn = dataSource.getConnection()) {
            boolean originalAutoCommit = conn.getAutoCommit();
            conn.setAutoCommit(false);
            try {
                ScriptUtils.executeSqlScript(
                        conn,
                        new EncodedResource(new InputStreamResource(sqlInputStream), StandardCharsets.UTF_8)
                );
                conn.commit();
                serviceTools.log("Успешно выполнен SQL-скрипт из файла: " + fileName);
            } catch (Exception e) {
                conn.rollback();
                throw e;
            } finally {
                conn.setAutoCommit(originalAutoCommit);
            }
        } catch (Exception e) {
            Throwable root = e;
            while (root.getCause() != null && root.getCause() != root) {
                root = root.getCause();
            }
            String detailedError = root.getMessage() != null ? root.getMessage() : e.getMessage();
            serviceTools.log("Ошибка выполнения SQL-скрипта (" + fileName + "): " + detailedError);
            throw new RuntimeException(detailedError, e);
        }
    }
    /**
     * Формирует полный SQL-дамп всех пользовательских таблиц текущей базы данных в диалекте MySQL 8.x / MariaDB.
     * <p>
     * Скрипт включает:
     * <ul>
     *   <li>Установку кодировки {@code utf8mb4} и временное отключение проверки внешних ключей ({@code FOREIGN_KEY_CHECKS = 0});</li>
     *   <li>Безопасную очистку целевых таблиц ({@code TRUNCATE TABLE}) перед загрузкой;</li>
     *   <li>Инструкции {@code INSERT INTO ... VALUES (...)} с сохранением оригинальных {@code id} и связей подотчётов;</li>
     *   <li>Восстановление проверки внешних ключей ({@code FOREIGN_KEY_CHECKS = 1}) в конце файла.</li>
     * </ul>
     *
     * @return контейнер {@link BackupArchive} с именем {@code .sql}-файла и его содержимым в кодировке UTF-8
     * @throws Exception при ошибке чтения таблиц из текущей базы данных SQLite
     */
    public BackupArchive exportToMysqlSql() throws Exception {

        String rawAppVer = (appVersion != null && !appVersion.isBlank()) ? appVersion.trim() : "unknown";
        String appVerTag = rawAppVer.startsWith("v") || rawAppVer.startsWith("V") ? rawAppVer : "v" + rawAppVer;
        String ts = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm"));
        String sqlFilename = "finsluzhenie_mysql_" + appVerTag + "_" + ts + ".sql";

        StringBuilder sql = new StringBuilder();
        sql.append("-- Экспорт базы данных «ФинСлужение» для загрузки в MySQL / MariaDB\n");
        sql.append("-- Дата формирования: ").append(LocalDateTime.now().format(DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm:ss"))).append("\n\n");
        sql.append("SET NAMES utf8mb4;\n");
        sql.append("SET FOREIGN_KEY_CHECKS = 0;\n\n");

        // Фиксированный порядок выгрузки таблиц: сначала справочники, настройки и закрытые периоды, затем операции
        List<String> orderedTables = List.of(
                "system_settings",
                "app_users",
                "closed_periods",
                "expense_categories",
                "income_categories",
                "projects",
                "transactions",
                "budget_groups",
                "budget_group_categories"
        );
        try (Connection conn = dataSource.getConnection();
             Statement metaStmt = conn.createStatement()) {

            // Проверяем, какие таблицы реально существуют в базе данных
            Set<String> existingTables = new HashSet<>();
            try (ResultSet rs = metaStmt.executeQuery(
                    "SELECT name FROM sqlite_master WHERE type='table' AND name NOT LIKE 'sqlite_%';")) {
                while (rs.next()) {
                    existingTables.add(rs.getString(1).toLowerCase(Locale.ROOT));
                }
            }

            for (String table : orderedTables) {
                if (!existingTables.contains(table)) {
                    continue;
                }

                sql.append("-- --------------------------------------------------------\n");
                sql.append("-- Таблица: `").append(table).append("`\n");
                sql.append("-- --------------------------------------------------------\n");
                sql.append("TRUNCATE TABLE `").append(table).append("`;\n");

                try (Statement dataStmt = conn.createStatement();
                     ResultSet rs = dataStmt.executeQuery("SELECT * FROM \"" + table + "\";")) {

                    var meta = rs.getMetaData();
                    int columnCount = meta.getColumnCount();

                    // Формируем список имён колонок в обратных кавычках MySQL
                    StringBuilder colsHeader = new StringBuilder();
                    for (int i = 1; i <= columnCount; i++) {
                        if (i > 1) colsHeader.append(", ");
                        colsHeader.append("`").append(meta.getColumnName(i)).append("`");
                    }

                    int rowCount = 0;
                    while (rs.next()) {
                        sql.append("INSERT INTO `").append(table).append("` (").append(colsHeader).append(") VALUES (");
                        for (int i = 1; i <= columnCount; i++) {
                            if (i > 1) sql.append(", ");
                            sql.append(formatSqlValueForMysql(rs.getObject(i)));
                        }
                        sql.append(");\n");
                        rowCount++;
                    }
                    sql.append("-- Выгружено записей: ").append(rowCount).append("\n\n");
                }
            }

            sql.append("SET FOREIGN_KEY_CHECKS = 1;\n");
            byte[] bytes = sql.toString().getBytes(StandardCharsets.UTF_8);
            serviceTools.log("Выполнен экспорт базы данных в формат MySQL: " + sqlFilename);
            return new BackupArchive(sqlFilename, bytes);

        } catch (Exception e) {
            serviceTools.log("Ошибка экспорта базы данных в формат MySQL: " + e.getMessage());
            throw e;
        }
    }

    /**
     * Преобразует значение ячейки из JDBC {@link ResultSet} в безопасный SQL-литерал для MySQL.
     *
     * @param val объект значения из колонки SQLite (может быть {@code null}, числом, строкой или массивом байт)
     * @return строковое представление значения для вставки в {@code VALUES (...)} (никогда не {@code null})
     */
    private String formatSqlValueForMysql(Object val) {
        if (val == null) {
            return "NULL";
        }
        if (val instanceof Number || val instanceof Boolean) {
            return val.toString();
        }
        // Экранируем обратные слэши, одинарные кавычки и спецсимволы переноса строки для MySQL
        String str = val.toString()
                .replace("\\", "\\\\")
                .replace("'", "\\'")
                .replace("\r", "\\r")
                .replace("\n", "\\n")
                .replace("\0", "");
        return "'" + str + "'";
    }

}
