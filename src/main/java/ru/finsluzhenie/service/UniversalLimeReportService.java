package ru.finsluzhenie.service;

import jakarta.persistence.Table;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;
import ru.finsluzhenie.config.ServiceTools;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;


/**
 * Универсальный сервис упаковки печатных пакетов LimeReport (.lrd).
 * Не выполняет запросов к БД и не зависит от бизнес-логики отчётов:
 * принимает готовый контейнер строк {@link ObjectOfUnification} и имя шаблона,
 * генерирует файл data.xml и упаковывает его вместе с шаблоном report.xml.
 */
@Service
public class UniversalLimeReportService {

    private final ServiceTools serviceTools;

    public UniversalLimeReportService(ServiceTools serviceTools) {
        this.serviceTools = serviceTools;
    }

    /**
     * Универсальный контейнер строк с набором колонок для формирования data.xml.
     *
     * @param tableName имя главной таблицы (используется как открывающий/закрывающий XML-тег каждой строки)
     * @param rows      список строк, где каждая строка — карта "имя_колонки -> значение"
     */
    public record ObjectOfUnification(
            String tableName,
            List<Map<String, Object>> rows
    ) {
        public ObjectOfUnification {
            tableName = (tableName != null && !tableName.isBlank()) ? tableName : "items_row";
            rows = (rows != null) ? rows : List.of();
        }
    }

    /**
     * Формирует готовый архив .lrd (data.xml + report.xml) из переданного набора строк и имени шаблона.
     *
     * @param formName    имя файла шаблона в папке src/main/resources/reports/ (без расширения .xml)
     * @param unification готовый объект со строками и колонками данных
     * @return ненулевой массив байтов готового ZIP-архива (.lrd)
     * @throws IOException при ошибке чтения шаблона или записи в ZIP-поток
     */
    public byte[] buildLrd(String formName, ObjectOfUnification unification) throws IOException {
        try {
            if (formName == null || !formName.matches("^[a-zA-Z0-9_-]+$")) {
                throw new IllegalArgumentException("Некорректное имя шаблона отчёта: " + formName);
            }
            if (unification == null) {
                throw new IllegalArgumentException("Не передан набор данных ObjectOfUnification");
            }

            // 1. Генерируем XML-содержимое файла данных data.xml по строкам и колонкам
            String dataXmlContent = generateDataXml(unification);

            // 2. Загружаем файл разметки отчёта из src/main/resources/reports/<formName>.xml
            ClassPathResource templateResource = new ClassPathResource("reports/" + formName + ".xml");
            if (!templateResource.exists()) {
                throw new IllegalArgumentException("Файл шаблона не найден: reports/" + formName + ".xml");
            }

            // 3. Упаковываем data.xml и копию шаблона под именем report.xml в оперативной памяти
            try (ByteArrayOutputStream baos = new ByteArrayOutputStream();
                 ZipOutputStream zos = new ZipOutputStream(baos, StandardCharsets.UTF_8);
                 InputStream reportTemplateStream = templateResource.getInputStream()) {

                zos.putNextEntry(new ZipEntry("data.xml"));
                zos.write(dataXmlContent.getBytes(StandardCharsets.UTF_8));
                zos.closeEntry();

                zos.putNextEntry(new ZipEntry("report.xml"));
                reportTemplateStream.transferTo(zos);
                zos.closeEntry();

                zos.finish();
                return baos.toByteArray();
            }
        } catch (Exception ex) {
            serviceTools.log("Ошибка упаковки пакета LimeReport для формы '" + formName + "': " + ex.getMessage());
            throw ex;
        }
    }
    /**
     * Вспомогательный метод для извлечения имени таблицы БД из аннотации @Table у JPA-сущности.
     *
     * @param entityClass класс JPA-сущности (например, Transaction.class)
     * @return имя таблицы в нижнем регистре (никогда не возвращает null)
     */
    public String resolveTableName(Class<?> entityClass) {
        if (entityClass == null) {
            return "items_row";
        }
        Table tableAnnotation = entityClass.getAnnotation(Table.class);
        if (tableAnnotation != null && !tableAnnotation.name().isBlank()) {
            return tableAnnotation.name().toLowerCase(Locale.ROOT);
        }
        return entityClass.getSimpleName().toLowerCase(Locale.ROOT);
    }

    /**
     * Преобразует набор строк {@link ObjectOfUnification} в XML-строку формата:
     * <items> -> <tableName> -> <col>val</col> или <col/> -> </tableName> -> </items>.
     */
    private String generateDataXml(ObjectOfUnification unification) {
        StringBuilder xml = new StringBuilder();
        xml.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
        xml.append("<items>\n");

        String tagTable = escapeXmlTag(unification.tableName());

        for (Map<String, Object> row : unification.rows()) {
            if (row == null) {
                continue;
            }
            xml.append("  <").append(tagTable).append(">\n");

            for (Map.Entry<String, Object> col : row.entrySet()) {
                String colName = escapeXmlTag(col.getKey());
                Object val = col.getValue();

                if (val != null && !val.toString().isEmpty()) {
                    xml.append("    <").append(colName).append(">")
                            .append(escapeXmlValue(val.toString()))
                            .append("</").append(colName).append(">\n");
                } else {
                    xml.append("    <").append(colName).append("/>\n");
                }
            }

            xml.append("  </").append(tagTable).append(">\n");
        }

        xml.append("</items>\n");
        return xml.toString();
    }

    /** Экранирует спецсимволы XML в значениях ячеек. */
    private String escapeXmlValue(String s) {
        if (s == null) {
            return "";
        }
        return s.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&apos;");
    }

    /** Очищает имя колонки или таблицы для безопасного использования в качестве XML-тега. */
    private String escapeXmlTag(String tag) {
        if (tag == null || tag.isBlank()) {
            return "field";
        }
        return tag.replaceAll("[^a-zA-Z0-9_.-]", "_");
    }
}
