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
    /**
     * Глобальный перехватчик любых необработанных исключений (ошибки 500).
     * Гарантирует запись точной причины сбоя и места возникновения в {@link ServiceTools#log}
     * и возвращает пользователя на предыдущую или главную страницу с понятным сообщением.
     *
     * @param ex      перехваченное исключение
     * @param request текущий HTTP-запрос
     * @return редирект на страницу, с которой пришёл запрос (или на главную)
     */
    @ExceptionHandler(Exception.class)
    public String handleInternalError(Exception ex,
                                      HttpServletRequest request,
                                      org.springframework.web.servlet.mvc.support.RedirectAttributes redirectAttributes) {
        String uri = (request != null && request.getRequestURI() != null)
                ? request.getRequestURI()
                : "неизвестный URL";

        Throwable rootCause = org.springframework.core.NestedExceptionUtils.getMostSpecificCause(ex);
        String details = (rootCause != null && rootCause.getMessage() != null)
                ? rootCause.getMessage()
                : ex.getMessage();

        serviceTools.log("Внутренняя ошибка (500) на " + uri + ": " + ex.getClass().getSimpleName() + " — " + details);

        redirectAttributes.addFlashAttribute("errorMsg", "❌ Ошибка выполнения операции: " + details);
        String referer = (request != null) ? request.getHeader("Referer") : null;
        return (referer != null && !referer.isBlank()) ? "redirect:" + referer : "redirect:/";
    }

}
