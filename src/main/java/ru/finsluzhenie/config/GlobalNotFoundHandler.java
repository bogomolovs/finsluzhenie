package ru.finsluzhenie.config;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.servlet.NoHandlerFoundException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

/**
 * Глобальный перехватчик ошибок 404 (отсутствующих страниц и статических файлов).
 * Вместо стандартной страницы ошибки браузера логирует отсутствие ресурса и перенаправляет
 * пользователя на главную страницу с параметром уведомления.
 */
@ControllerAdvice
public class GlobalNotFoundHandler {

    private final ServiceTools serviceTools;

    public GlobalNotFoundHandler(ServiceTools serviceTools) {
        this.serviceTools = serviceTools;
    }

    /**
     * Перехватывает запросы к несуществующим статическим файлам (например, /lrd_setup.zip)
     * и неизвестным маршрутам без возврата 404-страницы.
     */
    @ExceptionHandler({NoResourceFoundException.class, NoHandlerFoundException.class})
    public String handleNotFound(Exception ex, HttpServletRequest request) {
        String uri = (request != null && request.getRequestURI() != null)
                ? request.getRequestURI()
                : "неизвестный ресурс";

        serviceTools.log("Запрошен отсутствующий файл или страница (404): " + uri);
        return "redirect:/?fileMissing=true";
    }
}
