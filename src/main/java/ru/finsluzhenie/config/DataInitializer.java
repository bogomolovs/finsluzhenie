package ru.finsluzhenie.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.CommandLineRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.jdbc.core.JdbcTemplate;
import ru.finsluzhenie.controller.PeriodClosingController;
import ru.finsluzhenie.model.*;
import ru.finsluzhenie.repository.*;

import java.time.LocalDate;
import java.util.Optional;
import java.util.List;



/**
 * Конфигурационный класс первичной инициализации данных при старте приложения «ФинСлужение».
 * <p>
 * При каждом запуске проверяет и при необходимости заполняет:
 * <ul>
 *   <li>Версию схемы базы данных в таблице системных настроек ({@code db.schema.version});</li>
 *   <li>Базовый справочник категорий расходов (типов трат);</li>
 *   <li>Базовый справочник категорий поступлений (типов прихода);</li>
 *   <li>Начальную учётную запись кассира в таблице {@code app_users} (если таблица пуста).</li>
 * </ul>
 */
@Configuration
public class DataInitializer {

    /**
     * Актуальная версия программного обеспечения, загружаемая из {@code pom.xml} через {@code application.properties}.
     */
    public static String APP_VERSION;
    /**
     * Инициализирует статическое поле версии ПО значением из конфигурации при старте Spring.
     *
     * @param version строка версии приложения из свойства {@code app.version}
     */
    @Value("${app.version:v2.3.0}")
    public void setAppVersion(String version) {
        APP_VERSION = version.trim();
    }
    /**
     * Ключ записи версии схемы БД в таблице {@code system_settings}.
     */
    public static final String DB_VERSION_KEY = "db.schema.version";

    /**
     * Ожидаемая версия схемы базы данных (v4 включает таблицу пользователей {@code app_users}).
     */
    public static final int EXPECTED_DB_VERSION = 8;

    // Логин первоначального кассира из конфигурации / переменных окружения
    @Value("${app.security.username:kassir}")
    private String initialAdminUsername;

    // Пароль первоначального кассира из конфигурации / переменных окружения
    @Value("${app.security.password:}")
    private String initialAdminPassword;

    /**
     * Бин стартовой инициализации справочников, версии схемы БД и учётной записи первого кассира.
     *
     * @param expenseCategoryRepo репозиторий категорий расходов
     * @param incomeCategoryRepo  репозиторий категорий приходов
     * @param settingRepo         репозиторий системных настроек
     * @param appUserRepo         репозиторий пользователей
     * @param passwordEncoder     кодировщик паролей BCrypt
     * @param serviceTools        инструмент персонального аудит-логирования
     * @return компонент {@link CommandLineRunner}, выполняемый после запуска контекста Spring
     */
    @Bean
    public CommandLineRunner initDatabase(ExpenseCategoryRepository expenseCategoryRepo,
                                          IncomeCategoryRepository incomeCategoryRepo,
                                          SystemSettingRepository settingRepo,
                                          AppUserRepository appUserRepo,
                                          PasswordEncoder passwordEncoder,
                                          ServiceTools serviceTools,
                                          ClosedPeriodRepository closedPeriodRepo,
                                          JdbcTemplate jdbcTemplate) {
        return args -> {
            // 1. Инициализация или актуализация версии схемы базы данных
            Optional<SystemSetting> versionOpt = settingRepo.findById(DB_VERSION_KEY);
            if (versionOpt.isEmpty()) {
                settingRepo.save(new SystemSetting(DB_VERSION_KEY, String.valueOf(EXPECTED_DB_VERSION)));
                serviceTools.log("Инициализирована схема БД версии v" + EXPECTED_DB_VERSION);
            } else {
                SystemSetting versionSetting = versionOpt.get();
                try {
                    int currentVer = Integer.parseInt(versionSetting.getValue().trim());
                    if (currentVer < EXPECTED_DB_VERSION) {
                        if (currentVer < 8) {
                            try {
                                List<String> oldIndexes = jdbcTemplate.queryForList(
                                        "SELECT name FROM sqlite_master WHERE type='index' AND tbl_name='expense_categories' AND sql LIKE '%UNIQUE%'",
                                        String.class
                                );
                                for (String idxName : oldIndexes) {
                                    if (idxName != null && !idxName.startsWith("sqlite_autoindex_")) {
                                        jdbcTemplate.execute("DROP INDEX IF EXISTS \"" + idxName + "\"");
                                    }
                                }
                            } catch (Exception e) {
                                serviceTools.log("Предупреждение при обновлении индексов expense_categories (v8): " + e.getMessage());
                            }
                        }
                        versionSetting.setValue(String.valueOf(EXPECTED_DB_VERSION));
                        settingRepo.save(versionSetting);
                        serviceTools.log("Схема БД обновлена с v" + currentVer + " до v" + EXPECTED_DB_VERSION);
                    }                } catch (NumberFormatException e) {
                    serviceTools.log("Предупреждение: некорректное значение версии БД, установлено v" + EXPECTED_DB_VERSION);
                    versionSetting.setValue(String.valueOf(EXPECTED_DB_VERSION));
                    settingRepo.save(versionSetting);
                }
            }
            // 1.1. Автоматическая миграция старой одиночной даты закрытия периода в таблицу closed_periods (схема v5)
            settingRepo.findById(PeriodClosingController.LOCK_DATE_KEY).ifPresent(oldSetting -> {
                try {
                    LocalDate oldLockDate = LocalDate.parse(oldSetting.getValue().trim());
                    if (closedPeriodRepo.count() == 0) {
                        // Переносим прежнее закрытие как интервал с начала учёта по oldLockDate включительно
                        closedPeriodRepo.save(new ClosedPeriod(
                                LocalDate.of(2000, 1, 1),
                                oldLockDate,
                                "Перенесено при обновлении на схему v5"
                        ));
                        serviceTools.log("Миграция v5: старая дата закрытия по " + oldLockDate + " перенесена в таблицу closed_periods.");
                    }
                    settingRepo.delete(oldSetting);
                } catch (Exception e) {
                    serviceTools.log("Предупреждение при миграции даты закрытия: " + e.getMessage());
                }
            });

            // 2. Инициализация базового справочника категорий расходов, если таблица пуста
            if (expenseCategoryRepo.count() == 0) {
                expenseCategoryRepo.saveAll(List.of(
                        new ExpenseCategory("Продукты и хозтовары"),
                        new ExpenseCategory("Коммунальные услуги"),
                        new ExpenseCategory("Транспорт и ГСМ"),
                        new ExpenseCategory("Связь и интернет"),
                        new ExpenseCategory("Канцтовары и обслуживание"),
                        new ExpenseCategory("Подотчет"),
                        new ExpenseCategory("Прочие расходы")
                ));
                serviceTools.log("Заполнен стартовый справочник категорий расходов.");
            }

            // 3. Инициализация базового справочника категорий поступлений, если таблица пуста
            if (incomeCategoryRepo.count() == 0) {
                incomeCategoryRepo.saveAll(List.of(
                        new IncomeCategory("Пожертвования"),
                        new IncomeCategory("Целевые взносы"),
                        new IncomeCategory("Возврат подотчетных средств"),
                        new IncomeCategory("Прочие поступления")
                ));
                serviceTools.log("Заполнен стартовый справочник категорий поступлений.");
            }

            // 4. Инициализация первого пользователя-кассира из переменных окружения, если таблица app_users пуста
            if (appUserRepo.count() == 0) {
                String cleanLogin = (initialAdminUsername != null && !initialAdminUsername.trim().isEmpty())
                        ? initialAdminUsername.trim()
                        : "kassir";
                String cleanPass = (initialAdminPassword != null) ? initialAdminPassword.trim() : "";

                if (cleanPass.isEmpty()) {
                    serviceTools.log("КРИТИЧЕСКАЯ ОШИБКА: таблица пользователей пуста, а пароль начального кассира (app.security.password) не задан!");
                    throw new IllegalStateException("Не задан пароль начального кассира в переменных окружения (app.security.password)!");
                }

                AppUser defaultCashier = new AppUser(
                        cleanLogin,
                        passwordEncoder.encode(cleanPass),
                        UserRole.CASHIER
                );
                appUserRepo.save(defaultCashier);
                serviceTools.log("Создан начальный пользователь-кассир «" + cleanLogin + "» в базе данных.");
            }
        };
    }

    /**
     * Удаляет устаревший функциональный индекс по выражению до запуска Hibernate SchemaMigrator,
     * так как Hibernate 7.4 не поддерживает индексы SQLite по выражениям (COALESCE/LOWER).
     */
    @Bean
    public static org.springframework.beans.factory.config.BeanPostProcessor sqliteIndexCleanupPostProcessor() {
        return new org.springframework.beans.factory.config.BeanPostProcessor() {
            @Override
            public Object postProcessAfterInitialization(Object bean, String beanName) {
                if (bean instanceof javax.sql.DataSource ds) {
                    try (java.sql.Connection conn = ds.getConnection();
                         java.sql.Statement st = conn.createStatement()) {
                        st.execute("DROP INDEX IF EXISTS idx_exp_cat_parent_name");
                    } catch (Exception ignored) {
                    }
                }
                return bean;
            }
        };
    }

}

