package ru.finsluzhenie.config;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
//import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.DisabledException;
import org.springframework.security.authentication.LockedException;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.AuthenticationFailureHandler;
import org.springframework.security.web.authentication.AuthenticationSuccessHandler;
import org.springframework.security.web.authentication.logout.LogoutSuccessHandler;
import org.springframework.beans.factory.annotation.Value;
import ru.finsluzhenie.service.CustomUserDetailsService;

import java.io.IOException;

/**
 * Конфигурация безопасности приложения «ФинСлужение» на базе Spring Security.
 * <p>
 * Отвечает за:
 * <ul>
 *   <li>Аутентификацию пользователей по таблице {@code app_users} в БД SQLite ({@link CustomUserDetailsService});</li>
 *   <li>Ролевое разграничение доступа:
 *       <ul>
 *         <li>{@code CASHIER} (Кассир) — полный доступ ко всем разделам, операциям, настройкам и отчётам;</li>
 *         <li>{@code REPORTER} (Пользователь отчётов) — доступ исключительно на чтение журнала,
 *             детализации подотчётов и формирование/выгрузку отчётов.</li>
 *       </ul>
 *   </li>
 *   <li>Защиту формы входа от подбора пароля ({@link LoginAttemptService}) и аудит всех событий входа/выхода.</li>
 * </ul>
 */
@Configuration
@EnableWebSecurity
public class SecurityConfig {
    // Секретный ключ для подписи долгосрочных cookie «Запомнить меня»
    @Value("${app.security.remember-me-key:finsluzhenie-default-remember-me-secret-key-2026}")
    private String rememberMeKey;
    // Сервис защиты от подбора паролей по IP-адресу
    private final LoginAttemptService loginAttemptService;
    // Сервис персонального аудит-логирования событий безопасности
    private final ServiceTools serviceTools;
    // Сервис загрузки учётных записей пользователей из базы данных SQLite
    private final CustomUserDetailsService customUserDetailsService;

    /**
     * Конструктор внедрения зависимостей конфигурации безопасности.
     *
     * @param loginAttemptService      сервис защиты от брутфорс-атак
     * @param serviceTools             инструмент записи в персональный аудит-лог
     * @param customUserDetailsService сервис загрузки пользователей из БД
     */
    public SecurityConfig(LoginAttemptService loginAttemptService,
                          ServiceTools serviceTools,
                          CustomUserDetailsService customUserDetailsService) {
        this.loginAttemptService = loginAttemptService;
        this.serviceTools = serviceTools;
        this.customUserDetailsService = customUserDetailsService;
    }

    /**
     * Создаёт кодировщик паролей на базе криптографического алгоритма BCrypt.
     *
     * @return экземпляр {@link BCryptPasswordEncoder}
     */
    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }
    /**
     * Настраивает цепочку фильтров безопасности HTTP: правила доступа по ролям, форму входа,
     * обработчики успешной/неуспешной аутентификации, выход из системы и обработку отказа в доступе (403).
     *
     * @param http объект конфигурации безопасности HTTP-запросов
     * @return сконфигурированная цепочка {@link SecurityFilterChain}
     * @throws Exception при ошибке инициализации правил безопасности
     */
    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        http
                .userDetailsService(customUserDetailsService)
                .authorizeHttpRequests(auth -> auth

                        // Публичные ресурсы: страница входа, статика и файлы PWA (манифест, Service Worker, офлайн-страница)
                        .requestMatchers(
                                "/login", "/error",
                                "/css/**", "/js/**", "/images/**",
                                "/favicon.png", "/manifest.json", "/sw.js", "/offline.html",
                                "/icon-192.png", "/icon-512.png", "/lrd_logo.png", "/lrd_setup.zip"
                        ).permitAll()

                        // Маршруты на чтение, доступные обеим ролям (Кассиру и Пользователю отчётов)
                        .requestMatchers(HttpMethod.GET, "/", "/advance/*", "/reports", "/budget", "/reports/**", "/api/reports/**").hasAnyRole("CASHIER", "REPORTER")
                        // Персональные настройки интерфейса (ширина колонок журнала для каждого пользователя и устройства)
                        .requestMatchers("/api/ui/**").hasAnyRole("CASHIER", "REPORTER")

                        // Все остальные маршруты разрешены ТОЛЬКО Кассиру
                        .anyRequest().hasRole("CASHIER")
                )
                .formLogin(form -> form
                        .loginPage("/login")
                        .loginProcessingUrl("/login")
                        .successHandler(authenticationSuccessHandler())
                        .failureHandler(authenticationFailureHandler())
                        .permitAll()
                )
                .rememberMe(remember -> remember
                        .key(rememberMeKey)
                        .rememberMeParameter("remember-me")
                        .tokenValiditySeconds(30 * 24 * 60 * 60) // 30 дней
                        .userDetailsService(customUserDetailsService)
                )
                .logout(logout -> logout
                        .logoutUrl("/logout")
                        .logoutSuccessHandler(logoutSuccessHandler())
                        .invalidateHttpSession(true)
                        .deleteCookies("JSESSIONID", "remember-me")
                        .permitAll()
                )
                .exceptionHandling(ex -> ex
                        // При попытке пользователя отчётов открыть закрытый раздел возвращаем на главную с уведомлением
                        .accessDeniedHandler((request, response, accessDeniedException) -> {
                            String user = (request.getUserPrincipal() != null) ? request.getUserPrincipal().getName() : "неизвестный";
                            serviceTools.log("Отказ в доступе (403): пользователь «" + user + "» попытался обратиться к " + request.getRequestURI());
                            response.sendRedirect("/?accessDenied=true");
                        })
                );

        return http.build();
    }

    /**
     * Обработчик успешного входа в систему: сбрасывает счётчик неудачных попыток для IP
     * и фиксирует факт авторизации с указанием логина и роли в персональном аудит-логе.
     *
     * @return обработчик {@link AuthenticationSuccessHandler}
     */
    @Bean
    public AuthenticationSuccessHandler authenticationSuccessHandler() {        return (HttpServletRequest request, HttpServletResponse response, Authentication authentication) -> {
        String ip = getClientIp(request);

        // Защита: если IP уже заблокирован за перебор, не пускаем даже при правильном пароле
        if (loginAttemptService.isBlocked(ip)) {
            SecurityContextHolder.clearContext();
            if (request.getSession(false) != null) {
                request.getSession(false).invalidate();
            }
            serviceTools.log("БЛОКИРОВКА ВХОДА: попытка входа с заблокированного IP: " + ip
                    + " (пользователь: «" + authentication.getName() + "»)");
            response.sendRedirect("/login?blocked=true");
            return;
        }

        loginAttemptService.loginSucceeded(ip);
        request.getSession().removeAttribute("LAST_LOGIN_USERNAME");
        serviceTools.log("Вход в систему: пользователь «" + authentication.getName()
                + "» (права: " + authentication.getAuthorities() + "), IP: " + ip);
        response.sendRedirect("/");
    };
    }

    /**
     * Обработчик неудачной попытки входа: учитывает ошибку в {@link LoginAttemptService},
     * записывает событие в аудит-лог и формирует понятный параметр ошибки для страницы входа.
     *
     * @return обработчик {@link AuthenticationFailureHandler}
     */
    @Bean
    public AuthenticationFailureHandler authenticationFailureHandler() {
        return (HttpServletRequest request, HttpServletResponse response, AuthenticationException exception) -> {
            String ip = getClientIp(request);
            String username = request.getParameter("username");
            String cleanUser = (username != null && !username.trim().isEmpty()) ? username.trim() : "не указан";

            if (username != null && !username.trim().isEmpty()) {
                request.getSession().setAttribute("LAST_LOGIN_USERNAME", username.trim());
            }

            if (loginAttemptService.isBlocked(ip) || exception instanceof LockedException) {
                serviceTools.log("Блокировка входа: попытка авторизации с заблокированного IP " + ip + " (логин: «" + cleanUser + "»)");
                response.sendRedirect("/login?blocked=true");
                return;
            }

            if (exception instanceof DisabledException) {
                serviceTools.log("Отказ во входе: учётная запись «" + cleanUser + "» отключена (IP: " + ip + ")");
                response.sendRedirect("/login?disabled=true");
                return;
            }

            loginAttemptService.loginFailed(ip);
            int remaining = loginAttemptService.getRemainingAttempts(ip);
            serviceTools.log("Неудачный вход: логин «" + cleanUser + "», IP: " + ip + " (осталось попыток: " + remaining + ")");

            if (remaining <= 0 || loginAttemptService.isBlocked(ip)) {
                response.sendRedirect("/login?blocked=true");
            } else {
                response.sendRedirect("/login?error=true&remaining=" + remaining);
            }
        };
    }

    /**
     * Обработчик выхода пользователя из системы с записью события в аудит-лог.
     *
     * @return обработчик {@link LogoutSuccessHandler}
     */
    @Bean
    public LogoutSuccessHandler logoutSuccessHandler() {
        return (HttpServletRequest request, HttpServletResponse response, Authentication authentication) -> {
            String user = (authentication != null) ? authentication.getName() : "неизвестный";
            serviceTools.log("Выход из системы: пользователь «" + user + "», IP: " + getClientIp(request));
            response.sendRedirect("/login?logout=true");
        };
    }

    /**
     * Извлекает реальный IP-адрес клиента с учётом прокси-сервера Nginx ({@code X-Forwarded-For} / {@code X-Real-IP}).
     *
     * @param request входящий HTTP-запрос
     * @return строковое представление IP-адреса клиента (никогда не {@code null})
     */
    private String getClientIp(HttpServletRequest request) {
        String xff = request.getHeader("X-Forwarded-For");
        if (xff != null && !xff.trim().isEmpty()) {
            return xff.split(",")[0].trim();
        }
        String realIp = request.getHeader("X-Real-IP");
        if (realIp != null && !realIp.trim().isEmpty()) {
            return realIp.trim();
        }
        String remoteAddr = request.getRemoteAddr();
        return (remoteAddr != null) ? remoteAddr : "unknown";
    }
}

