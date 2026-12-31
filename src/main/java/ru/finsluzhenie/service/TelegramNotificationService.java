package ru.finsluzhenie.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import ru.finsluzhenie.config.ServiceTools;

import java.net.InetSocketAddress;
import java.net.ProxySelector;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

/**
 * Сервис асинхронной отправки уведомлений о событиях системы в закрытый Telegram-канал.
 */
@Service
public class TelegramNotificationService {

    private final String botToken;
    private final String chatId;
    private final ServiceTools serviceTools;
    private final HttpClient httpClient;

    public TelegramNotificationService(@Value("${app.telegram.bot-token:}") String botToken,
                                       @Value("${app.telegram.chat-id:}") String chatId,
                                       @Value("${app.telegram.proxy-host:127.0.0.1}") String proxyHost,
                                       @Value("${app.telegram.proxy-port:0}") int proxyPort,
                                       ServiceTools serviceTools) {
        this.botToken = (botToken != null) ? botToken.trim() : "";
        this.chatId = (chatId != null) ? chatId.trim() : "";
        this.serviceTools = serviceTools;

        HttpClient.Builder builder = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(8));

        if (proxyPort > 0 && proxyHost != null && !proxyHost.isBlank()) {
            builder.proxy(ProxySelector.of(new InetSocketAddress(proxyHost.trim(), proxyPort)));
        }

        this.httpClient = builder.build();
    }

    public void sendMessage(String message) {
        if (botToken.isEmpty() || chatId.isEmpty() || message == null || message.isBlank()) {
            return;
        }

        try {
            String url = "https://" + "api.telegram.org/bot" + botToken + "/sendMessage"
                    + "?chat_id=" + URLEncoder.encode(chatId, StandardCharsets.UTF_8)
                    + "&parse_mode=HTML"
                    + "&text=" + URLEncoder.encode(message, StandardCharsets.UTF_8);

            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(url))
                    .timeout(Duration.ofSeconds(8))
                    .POST(HttpRequest.BodyPublishers.noBody())
                    .build();

            httpClient.sendAsync(request, HttpResponse.BodyHandlers.ofString())
                    .thenAccept(resp -> {
                        if (resp.statusCode() != 200) {
                            serviceTools.log("Ошибка отправки в Telegram (HTTP " + resp.statusCode() + "): " + resp.body());
                        }
                    })
                    .exceptionally(ex -> {
                        serviceTools.log("Сбой соединения с Telegram API: " + ex.getMessage());
                        return null;
                    });
        } catch (Exception ex) {
            serviceTools.log("Ошибка формирования запроса в Telegram: " + ex.getMessage());
        }
    }
}
