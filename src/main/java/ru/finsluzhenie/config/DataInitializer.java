package ru.finsluzhenie.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.CommandLineRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.crypto.password.PasswordEncoder;
import ru.finsluzhenie.model.AppUser;
import ru.finsluzhenie.model.ExpenseCategory;
import ru.finsluzhenie.model.IncomeCategory;
import ru.finsluzhenie.model.SystemSetting;
import ru.finsluzhenie.model.UserRole;
import ru.finsluzhenie.repository.AppUserRepository;
import ru.finsluzhenie.repository.ExpenseCategoryRepository;
import ru.finsluzhenie.repository.IncomeCategoryRepository;
import ru.finsluzhenie.repository.SystemSettingRepository;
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
    @Value("${app.version:v2.1.0}")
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
    public static final int EXPECTED_DB_VERSION = 4;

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
                                          ServiceTools serviceTools) {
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
                        versionSetting.setValue(String.valueOf(EXPECTED_DB_VERSION));
                        settingRepo.save(versionSetting);
                        serviceTools.log("Схема БД обновлена с v" + currentVer + " до v" + EXPECTED_DB_VERSION);
                    }
                } catch (NumberFormatException e) {
                    serviceTools.log("Предупреждение: некорректное значение версии БД, установлено v" + EXPECTED_DB_VERSION);
                    versionSetting.setValue(String.valueOf(EXPECTED_DB_VERSION));
                    settingRepo.save(versionSetting);
                }
            }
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
}

